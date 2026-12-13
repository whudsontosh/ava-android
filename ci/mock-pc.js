// A stand-in for Ava on a PC, for the emulator test (CI only). It speaks the same API as src/main/phone.ts and keeps
// notes on a real Ava Vault (pi/ava_vault.py from the Ava repo), so the app's notes go through the Pi's own code.
// When the app asks about a note page it plays Ava: adds marks, a diagram, a typed version and a quiz on the Pi.
'use strict';
const http = require('node:http');
const https = require('node:https');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { spawn, execFileSync } = require('node:child_process');

const PORT = Number(process.env.PORT || 47123);
const VAULT = process.env.VAULT_PY || path.join(__dirname, 'ava_vault.py');
const VPORT = 47911;
const TOKEN = 'test-token-0123456789';
const CODE = 'TESTCODE';
const log = (...a) => console.log(new Date().toISOString().slice(11, 19), ...a);

// ---- the Pi ---------------------------------------------------------------------------------------------------------
const vdir = fs.mkdtempSync(path.join(os.tmpdir(), 'vault-'));
const vconf = path.join(vdir, 'config.json');
fs.mkdirSync(path.join(vdir, 'root'));
fs.writeFileSync(vconf, JSON.stringify({ root: path.join(vdir, 'root'), port: VPORT, name: 'TestPi' }));
const vcode = execFileSync('python3', [VAULT, 'pair', '--config', vconf]).toString().match(/Code:\s+(\S+)/)[1];
const vproc = spawn('python3', [VAULT, 'serve', '--config', vconf], { stdio: ['ignore', 'inherit', 'inherit'] });
let vtoken = '';
function vault(method, sub, body, query = {}) {
  const qs = new URLSearchParams(query).toString();
  return new Promise((resolve, reject) => {
    const data = body === undefined ? null : Buffer.from(JSON.stringify(body));
    const r = https.request({ host: '127.0.0.1', port: VPORT, path: sub + (qs ? `?${qs}` : ''), method, rejectUnauthorized: false,
      headers: { ...(vtoken ? { Authorization: `Bearer ${vtoken}` } : {}), ...(data ? { 'Content-Type': 'application/json', 'Content-Length': data.length } : {}) } }, (res) => {
      const chunks = []; res.on('data', (c) => chunks.push(c)); res.on('end', () => { let j = {}; try { j = JSON.parse(Buffer.concat(chunks).toString() || '{}'); } catch { /* fine */ } resolve({ status: res.statusCode, body: j }); });
    });
    r.on('error', reject); if (data) r.write(data); r.end();
  });
}
async function pairVault() {
  for (let i = 0; i < 40; i++) {
    try { const r = await vault('POST', '/pair', { code: vcode, device: 'mock pc' }); if (r.body.token) { vtoken = r.body.token; log('vault paired'); return; } } catch { /* starting */ }
    await new Promise((r) => setTimeout(r, 250));
  }
  throw new Error('vault did not start');
}

// ---- events ---------------------------------------------------------------------------------------------------------
const clients = new Set();
const send = (type, data) => { for (const c of clients) c.write(`data: ${JSON.stringify({ type, data })}\n\n`); };
let n = 0;
const stream = async (id, parts) => {
  for (const p of parts) {
    await new Promise((r) => setTimeout(r, 120));
    if (typeof p === 'string') for (const w of p.match(/.{1,12}/gs)) { send('chat', { type: 'delta', id, text: w }); await new Promise((r) => setTimeout(r, 15)); }
    else send('chat', { type: 'visuals', id, visuals: [p] });
  }
  send('chat', { type: 'done', id, stopped: false });
};

// ---- data -----------------------------------------------------------------------------------------------------------
const day = (o, h, m = 0) => { const d = new Date(); d.setDate(d.getDate() + o); d.setHours(h, m, 0, 0); return d.toISOString(); };
const ymd = (o) => { const d = new Date(); d.setDate(d.getDate() + o); return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`; };
const home = () => ({
  version: '1.8.0', city: 'Calgary', syncing: false, syncError: '', syncedAt: Date.now() - 600_000,
  weather: { place: 'Calgary', now: { temp: -6.4, feels: -12, text: 'Light snow' }, days: [0, 1, 2, 3, 4, 5].map((o) => ({ date: ymd(o), hi: -2 + o, lo: -11 + o, pop: o === 0 ? 70 : 10, text: o === 0 ? 'Snow' : 'Partly cloudy' })) },
  week: [{ title: 'MATH 211 lecture', start: day(0, 23, 30), end: day(0, 23, 59), allDay: false, location: 'ST 140' }, { title: 'Study group', start: day(1, 14), end: day(1, 16), allDay: false }, { title: 'Finals week', start: day(2, 0), end: day(3, 0), allDay: true }],
  inbox: { unread: 3, items: [{ from: 'Prof. Lee', subject: 'Assignment 6 posted', needs: 'Reply' }, { from: 'Library', subject: 'Book due Friday', needs: '' }] },
  reminders: [{ id: 'r1', text: 'Submit lab report', due: day(1, 9) }, { id: 'r2', text: 'Call home', due: day(0, 23, 50), repeat: 'weekly' }],
  notes: ['Buy printer paper', 'Ask about the midterm curve'],
  workflows: [{ id: 'w1', name: 'Start study session', description: 'Opens your notes and music' }],
  system: { monitors: ['2560×1440', '1920×1080'] },
});

const visual = { kind: 'bars', title: 'Hours studied this week', items: [{ label: 'Mon', value: 2 }, { label: 'Tue', value: 3.5 }, { label: 'Wed', value: 1 }, { label: 'Thu', value: 4 }] };

// ---- server ---------------------------------------------------------------------------------------------------------
const body = (req) => new Promise((resolve) => { const c = []; req.on('data', (x) => c.push(x)); req.on('end', () => { try { resolve(JSON.parse(Buffer.concat(c).toString() || '{}')); } catch { resolve({}); } }); });
const json = (res, code, b) => { res.writeHead(code, { 'Content-Type': 'application/json' }); res.end(JSON.stringify(b)); };
const stats = { asks: [], uploads: 0 };

// ---- study mode (the same shape as src/main/study.ts studyState) --------------------------------------------------------
const study = { session: null, settings: { sites: ['youtube.com', 'instagram.com'], apps: ['steam.exe'], android: [], delayMin: 5, pomodoro: { on: false, work: 50, brk: 10 }, schedule: [{ id: 's1', days: [1, 2, 3, 4], start: '19:00', end: '21:00', on: true }], mute: true }, attempts: [] };
const studyState = () => {
  const now = Date.now(); const s = study.session && now < Math.min(study.session.end, study.session.endAt || Infinity) ? study.session : null;
  const week = [6, 5, 4, 3, 2, 1, 0].map((i) => ({ day: ymd(-i), minutes: [40, 95, 0, 120, 60, 30, 20][6 - i], attempts: i === 0 ? study.attempts.length : 1 }));
  return { now, active: !!s, locked: !!s, phase: s ? 'study' : null, phaseEnds: s ? s.end : null, session: s, settings: study.settings, stats: { today: week[6], week, recent: study.attempts.slice(-20).reverse() }, nextScheduled: null, skipped: [] };
};
const studyChanged = () => { const st = studyState(); send('study', st); return st; };

http.createServer(async (req, res) => {
  const url = new URL(req.url, 'http://x');
  const p = url.pathname, m = req.method;
  if (p === '/api/pair' && m === 'POST') { const b = await body(req); return b.code === CODE ? json(res, 200, { token: TOKEN, pc: 'TEST-PC', device: { id: 'd1', name: b.name } }) : json(res, 403, { error: 'That pairing code expired.' }); }
  if (p === '/test/state') {
    const idx = await vault('GET', '/notes');
    const full = await Promise.all((idx.body.notes || []).map((x) => vault('GET', '/notes/get', undefined, { id: x.id })));
    return json(res, 200, { study: { android: study.settings.android, attempts: study.attempts.map((x) => x.what), endAt: study.session?.endAt ?? null }, asks: stats.asks, notes: full.map((r) => ({ id: r.body.id, title: r.body.title, urev: r.body.urev, arev: r.body.arev, strokes: (r.body.pages || []).reduce((a, pg) => a + pg.strokes.length, 0), pressures: [...new Set((r.body.pages || []).flatMap((pg) => pg.strokes.flatMap((s) => s.pts.filter((_, i) => i % 3 === 2))))].length, marks: (r.body.ava?.marks || []).length, keys: r.body.pages?.[0]?.strokes?.[0] ? Object.keys(r.body.pages[0].strokes[0]) : [] })) });
  }
  if (p === '/ui/visual.html' || p.startsWith('/ui/') || p.startsWith('/dist/') || p.startsWith('/node_modules/')) {
    // A plain stand-in for the PC's visuals page.
    if (p === '/ui/visual.html') { res.writeHead(200, { 'Content-Type': 'text/html' }); return res.end('<!doctype html><body style="margin:0;color:#bfede6;font:14px sans-serif;background:transparent"><div id=v></div><script>window.showVisual=function(v,w){var b=document.getElementById("v");b.innerHTML="<div style=\\"font:11px monospace;letter-spacing:2px;color:#6fa9a2\\">"+String(v.title).toUpperCase()+"</div>"+v.items.map(function(i){return "<div style=\\"margin:6px 0\\">"+i.label+" <span style=\\"display:inline-block;height:14px;width:"+(i.value*50)+"px;background:#5fd3e0\\"></span></div>"}).join("");if(window.AvaNative)AvaNative.height(document.documentElement.scrollHeight)}</script>'); }
    res.writeHead(404); return res.end();
  }
  if ((req.headers.authorization || '') !== `Bearer ${TOKEN}`) return json(res, 401, { error: 'not paired' });
  switch (`${m} ${p}`) {
    case 'GET /api/events':
      res.writeHead(200, { 'Content-Type': 'text/event-stream', 'Cache-Control': 'no-store' }); res.write(': hello\n\n');
      clients.add(res); req.on('close', () => clients.delete(res)); return;
    case 'GET /api/me': return json(res, 200, { pc: 'TEST-PC', version: '1.8.0' });
    case 'GET /api/home': return json(res, 200, home());
    case 'GET /api/study': return json(res, 200, studyState());
    case 'POST /api/study/start': { const b = await body(req); const now = Date.now(); study.session = { id: `s${now}`, start: now, end: now + (b.minutes || 50) * 60_000, source: 'button', pomodoro: null }; return json(res, 200, studyChanged()); }
    case 'POST /api/study/stop': { if (study.session) study.session.endAt = Date.now() + study.settings.delayMin * 60_000; return json(res, 200, studyChanged()); }
    case 'POST /api/study/cancel-stop': { if (study.session) delete study.session.endAt; return json(res, 200, studyChanged()); }
    case 'POST /api/study/settings': { const b = await body(req); study.settings = { ...study.settings, ...b }; return json(res, 200, studyChanged()); }
    case 'POST /api/study/attempt': { const b = await body(req); study.attempts.push({ at: Date.now(), what: b.what, device: 'tablet' }); log('study attempt', b.what); studyChanged(); return json(res, 200, { ok: true }); }
    case 'GET /api/notifications': return json(res, 200, { items: [], seq: 1 });
    case 'GET /api/projects': return json(res, 200, { projects: [{ id: 'p1', name: 'Kitchen reno', threads: [{ id: 't1', title: 'Cabinets', turns: 3 }] }] });
    case 'POST /api/ask': {
      const b = await body(req); const id = `a${++n}`; json(res, 200, { id });
      void stream(id, [`Here's this week so far. You studied **10.5 hours**, most on Thursday. The rate is $\\frac{10.5}{4} \\approx 2.6$ hours a day.\n\n`, visual, 'Keep Thursday\'s pace and you\'ll be ready for **MATH 211**.']);
      return;
    }
    case 'POST /api/stop': case 'POST /api/reset': case 'POST /api/sync': case 'POST /api/note': case 'POST /api/confirm': case 'POST /api/push-test': case 'POST /api/workflow': return json(res, 200, { ok: true });
    case 'GET /api/files': return json(res, 200, { folder: 'C:\\Users\\will\\Ava Share', files: [{ path: 'To phone/Lab 5.pdf', name: 'Lab 5.pdf', folder: 'To phone', size: 482113, mtime: Date.now() - 3600_000 }] });
    case 'GET /api/vault': {
      const r = await vault('GET', '/list', undefined, { path: url.searchParams.get('path') || '' });
      return json(res, 200, { paired: true, name: 'TestPi', path: r.body.path, items: r.body.items, total: r.body.total, free: 21e9, totalBytes: 29e9 });
    }
    case 'GET /api/clipboard': return json(res, 200, { text: 'copied on the PC' });
    case 'GET /api/screen': res.writeHead(404, { 'Content-Type': 'application/json' }); return res.end('{"error":"No screen in the test"}');
    case 'GET /api/notes/via': case 'POST /api/notes/via': case 'PUT /api/notes/via': {
      const sub = url.searchParams.get('sub');
      const q = Object.fromEntries([...url.searchParams.entries()].filter(([k]) => k !== 'sub'));
      const b = m === 'GET' ? undefined : await body(req);
      const r = await vault(m, sub, b, q);
      return json(res, r.status, r.body);
    }
    case 'POST /api/notes/ask': {
      const b = await body(req);
      const id = `a${++n}`;
      const imgs = (b.pages || []).map((pg) => ({ page: pg.page, bytes: Buffer.from(pg.data || '', 'base64').length, jpeg: Buffer.from(pg.data || '', 'base64').subarray(0, 2).toString('hex') === 'ffd8' }));
      stats.asks.push({ mode: b.mode, page: b.page, pages: imgs });
      log('notes ask', b.mode, JSON.stringify(imgs));
      json(res, 200, { id });
      // Plays Ava: marks on the Pi, then the answer.
      const svg = '<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 300 180"><line x1="20" y1="160" x2="280" y2="160" stroke="#555"/><line x1="20" y1="160" x2="20" y2="10" stroke="#555"/><line x1="20" y1="160" x2="150" y2="90" stroke="#1d3557" stroke-width="4"/><line x1="20" y1="160" x2="260" y2="30" stroke="#d62828" stroke-width="3" stroke-dasharray="8 6"/><text x="170" y="60" fill="#d62828" font-size="18">Av = λv</text></svg>';
      await vault('POST', '/notes/ava', { id: b.id, add: {
        marks: [{ page: 1, from: 2, to: 3, kind: 'fix', text: 'Eigenvalues solve $\\det(A - \\lambda I) = 0$, not $\\det(A) = \\lambda$.' }, { page: 1, from: 5, to: 5, kind: 'gap', text: 'Say what an eigenvector is: a non-zero $v$ with $Av = \\lambda v$.' }],
        diagrams: [{ page: 1, line: 9, svg, caption: 'An eigenvector keeps its direction' }],
        texts: [{ kind: 'tidy', markdown: '**Eigenvalues**\n\nFor a square matrix $A$, $\\lambda$ is an eigenvalue when $Av = \\lambda v$ for some $v \\neq 0$.\n\n- Solve $\\det(A - \\lambda I) = 0$' }],
        quizzes: [{ items: [{ q: 'What equation do eigenvalues satisfy?', a: '$\\det(A - \\lambda I) = 0$' }, { q: 'Can an eigenvector be zero?', a: 'No: $v \\neq 0$.' }] }],
      } });
      send('note', { id: b.id });
      void stream(id, ['I put **2 marks** beside your lines: the eigenvalue equation on lines 2–3, and a gap on line 5. I also drew a diagram.']);
      return;
    }
  }
  json(res, 404, { error: 'unknown' });
}).listen(PORT, '0.0.0.0', async () => { await pairVault(); log(`mock PC on ${PORT}`); fs.writeFileSync(path.join(os.tmpdir(), 'mock-ready'), '1'); });

process.on('exit', () => vproc.kill());
process.on('SIGTERM', () => { vproc.kill(); process.exit(0); });

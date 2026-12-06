'use strict';
// Music Mode for Android: the music screen. Native parts (MM.*) live in MainActivity.java.
const $ = (id) => document.getElementById(id);
const native = window.MM || null;   // missing when the page is opened in a normal browser for testing
const UA = 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0 Safari/537.36';
const SRC_COLOR = { SPOTIFY: '#00FF9C', YOUTUBE: '#FF003C', LOCAL: '#FCEE0A', MEDIA: '#00F0FF' };

// ------------------------------------------------------------------ helpers
function esc(s) { return String(s == null ? '' : s).replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c])); }
function fmt(sec) {
  sec = Math.max(0, Math.floor(sec || 0));
  const h = Math.floor(sec / 3600), m = Math.floor((sec % 3600) / 60), s = sec % 60;
  return h ? `${h}:${String(m).padStart(2, '0')}:${String(s).padStart(2, '0')}` : `${m}:${String(s).padStart(2, '0')}`;
}
function ago(ts) {
  const d = (Date.now() - ts) / 1000;
  if (d < 60) return 'JUST NOW';
  if (d < 3600) return Math.floor(d / 60) + 'M AGO';
  if (d < 86400) return Math.floor(d / 3600) + 'H AGO';
  if (d < 30 * 86400) return Math.floor(d / 86400) + 'D AGO';
  return new Date(ts).toLocaleDateString('en-GB', { day: '2-digit', month: 'short', year: 'numeric' }).toUpperCase();
}
const store = {
  get(k, d) { try { const v = localStorage.getItem('mm_' + k); return v == null ? d : JSON.parse(v); } catch (e) { return d; } },
  set(k, v) { try { localStorage.setItem('mm_' + k, JSON.stringify(v)); } catch (e) {} },
};
// settings that must survive even if the page storage is cleared go to Android's own settings store
const pref = {
  get(k) { return native ? native.getPref(k) : (localStorage.getItem('p_' + k) || ''); },
  set(k, v) { if (native) native.setPref(k, v || ''); else localStorage.setItem('p_' + k, v || ''); },
};

// web requests go through Android (no browser CORS limits); answers come back as 'http' events
let httpId = 0;
const httpWait = {};
function http(method, url, headers, body) {
  return new Promise((resolve, reject) => {
    if (!native) { reject(new Error('Only works inside the app')); return; }
    const id = 'h' + (++httpId);
    httpWait[id] = { resolve, reject };
    native.http(id, method, url, JSON.stringify(headers || {}), body || '');
  });
}

// ------------------------------------------------------------------ events from Android
const handlers = {};
window.mmEvent = (type, data) => { try { (handlers[type] || (() => {}))(data); } catch (e) { console.error(type, e); } };
handlers.http = (d) => { const w = httpWait[d.id]; if (w) { delete httpWait[d.id]; w.resolve(d); } };

// ------------------------------------------------------------------ clock with glitch
function tickClock() {
  const d = new Date();
  const t = String(d.getHours()).padStart(2, '0') + ':' + String(d.getMinutes()).padStart(2, '0');
  $('clockT').textContent = $('clockC').textContent = $('clockM').textContent = t;
  $('date').textContent = (d.toLocaleDateString('en-US', { weekday: 'short' }) + ' // ' +
    d.toLocaleDateString('en-GB', { day: '2-digit', month: 'short', year: 'numeric' }).replace(/ /g, '.')).toUpperCase();
}
setInterval(tickClock, 1000); tickClock();
setInterval(() => {
  if (document.hidden || Math.random() > 0.35) return;
  const r = () => (Math.random() - 0.5) * 16;
  $('clockC').style.transform = `translate(${r() - 3}px, ${r() / 4}px)`;
  $('clockM').style.transform = `translate(${r() + 3}px, ${r() / 4}px)`;
  setTimeout(() => { $('clockC').style.transform = 'translate(-3px,0)'; $('clockM').style.transform = 'translate(3px,0)'; }, 140);
}, 2200);

// ------------------------------------------------------------------ now playing
let now = {}, nowAt = 0, volDragging = false;
handlers.now = (n) => {
  now = n; nowAt = Date.now();
  const has = !!n.title;
  $('enableNow').classList.toggle('hidden', !!n.listener);
  $('title').textContent = has ? n.title : 'Nothing playing';
  $('artist').textContent = has ? (n.artist || '') : 'Play something on Spotify, YouTube or from the LOCAL tab.';
  const col = SRC_COLOR[n.source] || '#00F0FF';
  $('srcChip').textContent = has ? 'NOW_PLAYING // ' + n.source : 'NO_SIGNAL';
  $('srcChip').style.background = col;
  document.querySelector('#now .stripe').style.background = col;
  $('liveTag').textContent = has ? (n.playing ? '▶ LIVE' : '❚❚ PAUSED') : '';
  $('liveTag').style.color = n.playing ? '#00FF9C' : '#aaa';
  const img = $('artImg');
  if (n.art) { if (img.getAttribute('src') !== n.art) img.src = n.art; img.classList.add('on'); }
  else { img.classList.remove('on'); img.removeAttribute('src'); }
  $('playBtn').textContent = n.playing ? '❚❚' : '▶';
  if (!volDragging && typeof n.volume === 'number') setVolUi(n.volume);
  $('muteBtn').classList.toggle('muted', !!n.muted);
  $('muteBtn').textContent = n.muted ? 'VOL ✕' : 'VOL';
  drawProgress();
  if (has && n.playing && n.source === 'SPOTIFY') addRecent(n.title, n.artist);
};
function drawProgress() {
  let pos = now.pos || 0;
  if (now.playing) pos += (Date.now() - nowAt) / 1000;
  const len = now.len || 0;
  if (len > 1) pos = Math.min(pos, len);
  $('pos').textContent = len > 1 ? fmt(pos) : '--:--';
  $('len').textContent = len > 1 ? fmt(len) : '--:--';
  $('fill').style.width = (len > 1 ? (pos / len) * 100 : 0) + '%';
}
setInterval(drawProgress, 500);
function setVolUi(v) { const p = Math.round(v * 100); $('vol').value = p; $('vol').style.setProperty('--v', p + '%'); }
$('vol').addEventListener('input', (e) => { volDragging = true; setVolUi(e.target.value / 100); native && native.setVolume(e.target.value / 100); });
$('vol').addEventListener('change', () => { volDragging = false; });
$('muteBtn').onclick = () => native && native.toggleMute();
$('playBtn').onclick = () => native && native.media('toggle');
$('nextBtn').onclick = () => native && native.media('next');
$('prevBtn').onclick = () => native && native.media('prev');
$('enableNow').onclick = () => native && native.askNowPlaying();
$('leaveBtn').onclick = () => native && native.leave();

// ------------------------------------------------------------------ floating button (over other apps and games)
let perms = {};
function drawPerms() {
  const on = !!perms.floating;
  $('floatBtn').textContent = 'FLOAT BTN: ' + (on ? 'ON' : 'OFF');
  $('floatBtn').classList.toggle('off', !on);
}
handlers.perms = (p) => {
  const hadAudio = perms.audio;
  perms = p; drawPerms();
  if (p.audio && !hadAudio && tab === 'local') showLocal(true);
};
$('floatBtn').onclick = () => native && native.setFloating(!perms.floating);
function drawOff() {
  const on = offMode();
  $('offBtn').textContent = 'OFFLINE: ' + (on ? 'ON' : 'OFF');
  $('offBtn').classList.toggle('off', !on);
  document.querySelector('.sys').innerHTML = 'SYS.AUDIO <b>▮</b> ' + (isOffline() ? 'OFFLINE' : 'ONLINE');
}
$('offBtn').onclick = () => {
  pref.set('offMode', offMode() ? '' : '1');
  drawOff();
  spOffline = isOffline();
  setStatus(offMode() ? '> OFFLINE MODE // saved library + your Spotify downloads. Only the play command goes to Spotify.' : '> OFFLINE MODE OFF');
  if (tab === 'spotify') showSpotify(true);
};
window.addEventListener('online', drawOff);
window.addEventListener('offline', drawOff);
handlers.resume = () => { if (tab === 'local' && localSongs === null) showLocal(); };

// ------------------------------------------------------------------ library panel
let tab = store.get('tab', 'spotify');
const list = $('list');
function setStatus(t) {
  $('status').textContent = t || '';
  $('status').classList.toggle('hidden', !t);
  $('status').classList.toggle('err', /^!/.test(t || ''));
}
function render(items, opts) {
  opts = opts || {};
  $('setup').classList.toggle('hidden', !opts.setup);
  list.innerHTML = items.map((it, i) => {
    switch (it.kind) {
      case 'header': return `<div class="lh">// ${esc(it.text)}</div>`;
      case 'note': return `<div class="note">${esc(it.text)}</div>`;
      case 'buttons': return `<div class="btns">${it.buttons.map((b, j) =>
        `<button class="${b.style === 'primary' ? 'solid' : 'ghost' + (b.style === 'ghost' ? ' y' : '')}" data-i="${i}" data-b="${j}">${esc(b.text)}</button>`).join('')}</div>`;
      case 'playlist': return `<div class="plhead"><div class="thumb" style="${it.img ? `background-image:url('${esc(it.img)}')` : ''}">${it.img ? '' : '♪'}</div>
        <div class="tx"><div class="t1">${esc(it.title)}</div><div class="t2">${esc(it.sub)}</div></div></div>`;
      default: return `<button class="it${it.wide ? ' wide' : ''}" data-i="${i}"><div class="thumb" style="${it.img ? `background-image:url('${esc(it.img)}')` : ''}">${it.img ? '' : '♪'}</div>
        <div class="tx"><div class="t1">${esc(it.title)}</div><div class="t2">${esc(it.sub)}</div></div></button>`;
    }
  }).join('');
  list._items = items;
}
list.addEventListener('click', (e) => {
  const el = e.target.closest('[data-i]'); if (!el) return;
  const it = list._items[+el.dataset.i]; if (!it) return;
  const target = el.dataset.b != null ? it.buttons[+el.dataset.b].target : it.target;
  activate(target);
});
document.querySelectorAll('.tab').forEach((b) => b.addEventListener('click', () => {
  if (b.dataset.tab === 'spotify' && tab === 'spotify') libView = null;
  setStatus(''); openTab(b.dataset.tab);
}));
$('refresh').onclick = () => openTab(tab, true);
function openTab(t, fresh) {
  tab = t; store.set('tab', t);
  document.querySelectorAll('.tab').forEach((b) => b.classList.toggle('on', b.dataset.tab === t));
  list.scrollTop = 0;
  if (t === 'local') showLocal(fresh);
  else if (t === 'youtube') showYouTube();
  else showSpotify(fresh);
}

// ------------------------------------------------------------------ LOCAL: music files on the phone
let localSongs = null, localShown = [];
handlers.local = (songs) => { localSongs = songs; if (tab === 'local') drawLocal(); };
function showLocal(fresh) {
  if (!perms.audio) {
    render([{ kind: 'header', text: 'MY_MUSIC' },
      { kind: 'note', text: 'Music Mode needs permission to see the music files on your phone.' },
      { kind: 'buttons', buttons: [{ text: 'ALLOW MUSIC ACCESS', target: 'ask-audio', style: 'primary' }] }]);
    return;
  }
  if (localSongs && !fresh) { drawLocal(); return; }
  render([{ kind: 'header', text: 'MY_MUSIC' }, { kind: 'note', text: '> Looking for songs on your phone...' }]);
  native && native.loadLocal();
}
function drawLocal() {
  const songs = localSongs || [];
  localShown = songs;
  const items = [];
  if (songs.length) items.push({ kind: 'buttons', buttons: [{ text: 'PLAY ALL', target: 'local-all', style: 'primary' }, { text: 'SHUFFLE', target: 'local-shuffle', style: 'ghost' }] });
  items.push({ kind: 'header', text: `MY_MUSIC [${songs.length}]` });
  if (!songs.length) items.push({ kind: 'note', text: 'No songs found. Put MP3, M4A, FLAC, OGG or WAV files on your phone (Music or Download folder), then press refresh.' });
  songs.forEach((s, i) => items.push({ kind: 'item', title: s.title, sub: `${s.artist || 'UNKNOWN ARTIST'} // ${fmt(s.length)}`, target: 'local:' + i }));
  render(items);
}
function playLocal(songs, index) { setStatus(''); native && native.playLocal(JSON.stringify(songs), index); }

// ------------------------------------------------------------------ YOUTUBE: videos played in Music Mode
let ytHist = store.get('ytHist', []);
function cleanTitle(t) { return String(t || '').replace(/^\(\d+\)\s*/, '').replace(/\s*-\s*YouTube( Music)?$/, '').trim(); }
handlers.ytPlayed = (d) => {
  const m = /(?:[?&]v=|\/shorts\/|youtu\.be\/)([\w-]{11})/.exec(d.url || '');
  const title = cleanTitle(d.title);
  if (!m || !title || /^(YouTube|YouTube Music)$/i.test(title)) return;
  ytHist = ytHist.filter((v) => v.id !== m[1]);
  ytHist.unshift({ id: m[1], title, url: d.url, at: Date.now(), music: /music\.youtube/.test(d.url) });
  ytHist = ytHist.slice(0, 60);
  store.set('ytHist', ytHist);
  if (tab === 'youtube') showYouTube();
};
handlers.ytClosed = () => { if (tab === 'youtube') showYouTube(); };
function showYouTube() {
  const items = [{ kind: 'header', text: `PLAYED_HERE [${ytHist.length}]` }];
  if (!ytHist.length) items.push({ kind: 'note', text: 'Videos and songs you play in Music Mode\'s ad-free player show up here. Tap YOUTUBE or YT MUSIC to start, or search below.' });
  ytHist.forEach((v) => items.push({ kind: 'item', wide: true, title: v.title, sub: `${ago(v.at)} // ${v.music ? 'YT MUSIC' : 'YOUTUBE'}`,
    img: `https://i.ytimg.com/vi/${v.id}/mqdefault.jpg`, target: v.url }));
  render(items);
}

// ------------------------------------------------------------------ SPOTIFY
let recent = store.get('recent', []);
function addRecent(title, artist) {
  if (!title || (recent[0] && recent[0].title === title && recent[0].artist === artist)) return;
  recent.unshift({ title, artist, at: Date.now() });
  recent = recent.slice(0, 50);
  store.set('recent', recent);
  if (tab === 'spotify' && !sp.linked()) showSpotify();
}
function recentItems() {
  const items = [{ kind: 'header', text: 'RECENTLY_PLAYED' }];
  if (!recent.length) items.push({ kind: 'note', text: perms.listener ? 'Songs you play on Spotify will show up here.'
    : 'Songs you play on Spotify show up here once NOW_PLAYING is enabled (see the yellow note).' });
  recent.forEach((r) => items.push({ kind: 'item', title: r.title, sub: r.artist ? `${r.artist} // ${ago(r.at)}` : ago(r.at),
    target: 'find:' + r.title + '|' + (r.artist || '') }));
  return items;
}

const REDIRECT = 'musicmode://callback';
const SCOPES = 'playlist-read-private playlist-read-collaborative user-read-recently-played user-library-read user-modify-playback-state user-read-playback-state';
const LIKED_IMG = 'https://misc.scdn.co/liked-songs/liked-songs-300.png';
class SpotifyError extends Error { constructor(msg, code) { super(msg); this.code = code || 0; } }
const sp = {
  token: null, exp: 0,
  linked() { return !!(pref.get('spRefresh') && pref.get('spClientId')); },
  scope(n) { return (pref.get('spScope') || '').split(' ').includes(n); },
  errText(r) {
    try { const j = JSON.parse(r.body); const e = j.error; if (e && typeof e === 'object') return (e.message || '') + (e.reason ? ` [${e.reason}]` : ''); return j.error_description || String(e); }
    catch (x) { return r.status ? 'HTTP ' + r.status : String(r.body || 'no connection'); }
  },
  async postToken(form) {
    const body = Object.keys(form).map((k) => encodeURIComponent(k) + '=' + encodeURIComponent(form[k])).join('&');
    const r = await http('POST', 'https://accounts.spotify.com/api/token', { 'Content-Type': 'application/x-www-form-urlencoded' }, body);
    if (r.status !== 200) throw new SpotifyError(sp.errText(r), r.status);
    const j = JSON.parse(r.body);
    sp.token = j.access_token; sp.exp = Date.now() + ((j.expires_in || 3600) - 60) * 1000;
    if (j.refresh_token) pref.set('spRefresh', j.refresh_token);
    if (j.scope) pref.set('spScope', j.scope);
  },
  async getToken() {
    if (sp.token && Date.now() < sp.exp) return sp.token;
    if (!sp.linked()) throw new SpotifyError('Spotify is not linked.');
    await sp.postToken({ grant_type: 'refresh_token', refresh_token: pref.get('spRefresh'), client_id: pref.get('spClientId') });
    return sp.token;
  },
  async api(method, path, body) {
    const url = path.startsWith('http') ? path : 'https://api.spotify.com/v1' + path;
    const r = await http(method, url, { Authorization: 'Bearer ' + await sp.getToken(), 'Content-Type': 'application/json' },
      body ? JSON.stringify(body) : '');
    if (r.status >= 400 || r.status === 0) throw new SpotifyError(sp.errText(r), r.status);
    return r.body ? JSON.parse(r.body) : null;
  },
  async playlistTracks(uri) {
    if (uri === 'liked') {
      let out = [], page = await sp.api('GET', '/me/tracks?limit=50');
      const total = page.total;
      while (page) {
        (page.items || []).forEach((it) => { if (it && it.track && it.track.uri && !it.track.is_local) out.push(it.track); });
        page = page.next && out.length < 500 ? await sp.api('GET', page.next) : null;
      }
      return { tracks: out, total, embed: false };
    }
    const pid = uri.split(':').pop();
    let page;
    try {
      try { page = await sp.api('GET', `/playlists/${pid}/items?limit=100`); }
      catch (e) { page = await sp.api('GET', `/playlists/${pid}/tracks?limit=100`); }
    } catch (e) {
      if (e.code !== 403) throw e;
      return { tracks: await sp.embedTracks(pid), total: null, embed: true };   // playlists by other people
    }
    const out = [];
    while (page) {
      (page.items || []).forEach((it) => { const t = it && (it.track || it.item); if (t && t.uri && !t.is_local) out.push(t); });
      page = page.next && out.length < 300 ? await sp.api('GET', page.next) : null;
    }
    return { tracks: out, total: null, embed: false };
  },
  async embedTracks(pid) {
    const r = await http('GET', `https://open.spotify.com/embed/playlist/${pid}`, { 'User-Agent': UA });
    const m = /<script id="__NEXT_DATA__" type="application\/json">([\s\S]*?)<\/script>/.exec(r.body || '');
    if (!m) throw new SpotifyError('Spotify embed page changed; song list unavailable.');
    const rows = JSON.parse(m[1]).props.pageProps.state.data.entity.trackList || [];
    return rows.filter((x) => x && /^spotify:track:/.test(x.uri)).map((x) => ({ name: x.title, uri: x.uri, duration_ms: x.duration || 0,
      artists: (x.subtitle || '').split(', ').filter(Boolean).map((a) => ({ name: a })), album: null }));
  },
  // this phone among your Spotify devices (never your PC or another device)
  async device() {
    const devs = ((await sp.api('GET', '/me/player/devices')) || {}).devices || [];
    const phones = devs.filter((d) => !d.is_restricted && d.type === 'Smartphone');
    let names = [];
    try { names = JSON.parse(native.phoneNames()).map((n) => String(n).toLowerCase()); } catch (e) {}
    const mine = phones.find((d) => names.includes(String(d.name).toLowerCase()))
      || phones.find((d) => names.some((n) => n && String(d.name).toLowerCase().includes(n)));
    return mine || (phones.length === 1 ? phones[0] : null);
  },
};

// Your Spotify library is also saved on the phone, so it still shows (and plays through the Spotify app,
// which has your downloads) when there's no internet.
// OFFLINE MODE button: use only the saved library and Spotify's downloads, even with internet
const offMode = () => pref.get('offMode') === '1';
const isOffline = () => !navigator.onLine || offMode();
const offlineErr = (e) => isOffline() || (e && (e.code === 0 || /no connection|unable to resolve|failed to connect|timeout|timed out/i.test(e.message || '')));
const slimTrack = (t) => ({ name: t.name, uri: t.uri, duration_ms: t.duration_ms || 0, artists: (t.artists || []).map((a) => ({ name: a.name })),
  album: { images: (((t.album || {}).images) || []).slice(-1) } });
let libView = null, spCache = store.get('spLib', null), spCacheAt = 0;
const plInfo = {}, plCache = store.get('spPlaylists', {});
let spOffline = false;
function savePlaylists() {
  // keep the 20 playlists opened most recently, so the saved copy stays small
  const keys = Object.keys(plCache).sort((a, b) => plCache[b].at - plCache[a].at);
  keys.slice(20).forEach((k) => delete plCache[k]);
  store.set('spPlaylists', plCache);
}
async function showSpotify(fresh) {
  if (!sp.linked()) { render(recentItems(), { setup: true }); return; }
  if (libView) return showPlaylist(fresh);
  if (offMode()) {
    spOffline = true;
    if (spCache) return drawSpotify();
    render([{ kind: 'header', text: 'OFFLINE_MODE' }, { kind: 'note', text: 'Your Spotify library isn\'t saved on this phone yet. Turn OFFLINE MODE off once while you have internet, then it works offline.' }]);
    return;
  }
  if (!fresh && spCache && Date.now() - spCacheAt < 90000) return drawSpotify();
  if (spCache) drawSpotify(); else render([{ kind: 'note', text: '> Loading your Spotify library...' }]);
  try {
    const pl = await sp.api('GET', '/me/playlists?limit=50');
    const rec = await sp.api('GET', '/me/player/recently-played?limit=30');
    let liked = '?';
    if (sp.scope('user-library-read')) { try { liked = (await sp.api('GET', '/me/tracks?limit=1')).total; } catch (e) {} }
    const slimPl = { items: ((pl || {}).items || []).filter(Boolean).map((p) => ({ name: p.name, uri: p.uri, images: (p.images || []).slice(0, 1).concat((p.images || []).slice(-1)),
      tracks: { total: (p.tracks || {}).total != null ? p.tracks.total : ((p.items || {}).total != null ? p.items.total : '?') }, owner: { display_name: (p.owner || {}).display_name || '' } })) };
    const slimRec = { items: ((rec || {}).items || []).filter((it) => it && it.track).map((it) => ({ played_at: it.played_at, track: Object.assign(slimTrack(it.track), { id: it.track.id }) })) };
    spCache = { pl: slimPl, rec: slimRec, liked }; spCacheAt = Date.now(); spOffline = false;
    store.set('spLib', spCache);
    if (tab === 'spotify' && !libView) drawSpotify();
  } catch (e) {
    if (spCache && offlineErr(e)) { spOffline = true; if (tab === 'spotify' && !libView) drawSpotify(); return; }
    if (tab === 'spotify' && !libView) render([{ kind: 'header', text: 'SPOTIFY_LINK_ERROR' },
      { kind: 'note', text: `Could not load your Spotify library: ${e.message}. Press DISCONNECT and link again if this keeps happening.` },
      { kind: 'buttons', buttons: [{ text: 'DISCONNECT', target: 'sp-disconnect', style: 'back' }] }].concat(recentItems()));
  }
}
function drawSpotify() {
  const c = spCache, pls = ((c.pl || {}).items || []).filter(Boolean);
  const items = [];
  if (spOffline) items.push({ kind: 'note', text: '> OFFLINE // saved library. Tap a song or PLAY ALL: your downloaded songs play through Spotify without internet.' });
  items.push({ kind: 'header', text: `MY_PLAYLISTS [${pls.length + 1}]` });
  plInfo.liked = { name: 'Liked Songs', img: LIKED_IMG, total: c.liked, owner: 'YOU' };
  items.push({ kind: 'item', title: 'Liked Songs', sub: `${c.liked} TRACKS // YOU`, img: LIKED_IMG, target: 'view:liked' });
  pls.forEach((p) => {
    const imgs = p.images || [];
    const total = (p.tracks || {}).total != null ? p.tracks.total : ((p.items || {}).total != null ? p.items.total : '?');
    const owner = (p.owner || {}).display_name || '';
    plInfo[p.uri] = { name: p.name, img: imgs[0] ? imgs[0].url : '', total, owner };
    items.push({ kind: 'item', title: p.name, sub: `${total} TRACKS // ${owner}`.toUpperCase(), img: imgs.length ? imgs[imgs.length - 1].url : '', target: 'view:' + p.uri });
  });
  items.push({ kind: 'header', text: 'RECENTLY_PLAYED' });
  const seen = new Set();
  ((c.rec || {}).items || []).forEach((it) => {
    const t = it && it.track; if (!t || seen.has(t.id)) return; seen.add(t.id);
    const imgs = (t.album || {}).images || [];
    items.push({ kind: 'item', title: t.name, sub: `${(t.artists || []).map((a) => a.name).join(', ')} // ${ago(Date.parse(it.played_at))}`,
      img: imgs.length ? imgs[imgs.length - 1].url : '', target: 'play:|' + t.uri });
  });
  if (!seen.size) items.push({ kind: 'note', text: 'Nothing played recently.' });
  items.push({ kind: 'buttons', buttons: [{ text: 'DISCONNECT SPOTIFY', target: 'sp-disconnect', style: 'back' }] });
  render(items);
}
async function showPlaylist(fresh) {
  const uri = libView;
  const info = plInfo[uri] || { name: 'PLAYLIST', img: '', total: '?', owner: '' };
  const head = [{ kind: 'buttons', buttons: [{ text: '< BACK', target: 'back', style: 'back' }, { text: 'PLAY ALL', target: `play:${uri}|`, style: 'primary' }, { text: 'SHUFFLE', target: `shuffle:${uri}`, style: 'ghost' }] },
    { kind: 'playlist', title: info.name, img: info.img, sub: `${info.total} TRACKS // ${info.owner}`.toUpperCase() }];
  if (uri === 'liked' && !sp.scope('user-library-read')) {
    render(head.concat([{ kind: 'header', text: 'PERMISSION_NEEDED' }, { kind: 'note', text: 'Showing your Liked Songs needs one more Spotify permission. Press ENABLE, log in, then press Agree.' },
      { kind: 'buttons', buttons: [{ text: 'ENABLE LIKED SONGS', target: 'sp-connect', style: 'primary' }] }]));
    return;
  }
  const c = plCache[uri];
  if (offMode()) {
    if (c) return drawPlaylist(uri, head, c, true);
    render(head.concat([{ kind: 'header', text: 'OFFLINE' }, { kind: 'note', text: 'This playlist\'s song list wasn\'t saved yet (open it once with OFFLINE MODE off). Press PLAY ALL: downloaded songs play through Spotify.' }]));
    return;
  }
  if (c && !fresh && Date.now() - c.at < 120000) return drawPlaylist(uri, head, c);
  if (c) drawPlaylist(uri, head, c); else render(head.concat([{ kind: 'note', text: '> Loading songs...' }]));
  try {
    const r = await sp.playlistTracks(uri);
    if (libView !== uri) return;
    if (r.total != null) { info.total = r.total; head[1].sub = `${r.total} TRACKS // YOU`; }
    const oldArt = {}; ((c || {}).tracks || []).forEach((t) => { if (hasArt(t)) oldArt[t.uri] = t.album; });
    plCache[uri] = { tracks: r.tracks.map(slimTrack).map((t) => (hasArt(t) || !oldArt[t.uri] ? t : Object.assign(t, { album: oldArt[t.uri] }))), embed: r.embed, at: Date.now() };
    savePlaylists();
    drawPlaylist(uri, head, plCache[uri]);
  } catch (e) {
    if (libView !== uri) return;
    if (offlineErr(e)) {
      if (c) return drawPlaylist(uri, head, c, true);
      render(head.concat([{ kind: 'header', text: 'OFFLINE' }, { kind: 'note', text: 'This playlist\'s song list wasn\'t saved yet (open it once while online). Press PLAY ALL: downloaded songs play through Spotify without internet.' }]));
      return;
    }
    const note = e.code === 403 ? `Spotify only shows the song list for playlists you made. This one is by ${info.owner || 'someone else'}, so press PLAY ALL to play it.`
      : `Spotify would not send this playlist's songs (${e.message}). Press PLAY ALL to play it.`;
    render(head.concat([{ kind: 'header', text: 'TRACK_LIST_LOCKED' }, { kind: 'note', text: note }]));
  }
}
// Playlists by other people come without song pictures: get each one from Spotify's public preview (oEmbed),
// put it in the list as it arrives, and save it with the playlist
const artBusy = new Set();
const hasArt = (t) => !!((((t.album || {}).images) || [])[0]);
function setThumb(trackUri, url) {
  (list._items || []).forEach((it, i) => {
    if (!it.target || !it.target.endsWith('|' + trackUri)) return;
    it.img = url;
    const th = list.querySelector(`[data-i="${i}"] .thumb`);
    if (th) { th.style.backgroundImage = `url('${url.replace(/'/g, '%27')}')`; th.textContent = ''; }
  });
}
async function fillArt(uri) {
  const c = plCache[uri];
  if (!c || isOffline() || artBusy.has(uri)) return;
  const need = c.tracks.filter((t) => !hasArt(t));
  if (!need.length) return;
  artBusy.add(uri);
  let i = 0, got = 0;
  const worker = async () => {
    while (i < need.length) {
      const t = need[i++];
      try {
        const r = await http('GET', 'https://open.spotify.com/oembed?url=' + encodeURIComponent(t.uri), { 'User-Agent': UA });
        const url = JSON.parse(r.body || '{}').thumbnail_url;
        if (url) { t.album = { images: [{ url }] }; setThumb(t.uri, url); if (++got % 25 === 0) savePlaylists(); }
      } catch (e) {}
    }
  };
  await Promise.all([0, 1, 2, 3, 4, 5].map(worker));
  artBusy.delete(uri);
  if (got) savePlaylists();
}
function drawPlaylist(uri, head, c, offline) {
  const items = head.slice(), tracks = c.tracks;
  if (offline) items.push({ kind: 'note', text: '> OFFLINE // saved song list. Tap a song or PLAY ALL: downloaded songs play through Spotify without internet.' });
  const total = parseInt((plInfo[uri] || {}).total, 10) || 0;
  if (c.embed && total > tracks.length) {
    items.push({ kind: 'header', text: `TRACKS [SHOWING ${tracks.length} OF ${total}]` });
    items.push({ kind: 'note', text: `Spotify shows the first ${tracks.length} songs here. PLAY ALL plays all ${total}.` });
  } else items.push({ kind: 'header', text: `TRACKS [${tracks.length}]` });
  if (!tracks.length) items.push({ kind: 'note', text: 'No songs in this playlist.' });
  tracks.forEach((t, n) => {
    const imgs = ((t.album || {}).images) || [];
    items.push({ kind: 'item', title: `${String(n + 1).padStart(2, '0')}  ${t.name}`, sub: `${(t.artists || []).map((a) => a.name).join(', ')} // ${fmt((t.duration_ms || 0) / 1000)}`,
      img: imgs.length ? imgs[imgs.length - 1].url : '', target: `play:${uri}|${t.uri}` });
  });
  render(items);
  fillArt(uri);
}
// downloads live in playlists (and Liked Songs), so open the playlist; a song on its own opens its page
function spotifyAppUri(context, track) {
  if (context === 'liked') return 'spotify:collection:tracks';
  return context || track || 'spotify:';
}
function playInSpotifyApp(context, track) {
  native && native.open(spotifyAppUri(context, track));
  setStatus('> OFFLINE // opened in Spotify: press play there. Downloaded songs play without internet.');
}
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
// Plays inside the Spotify app without opening it: through Spotify's own media controls (needs NOW_PLAYING).
// Works offline with downloaded songs. Returns false if that isn't possible.
let spPending = null;
function playHere(context, track) {
  if (!native || !native.spotifyPlayHere || !perms.listener) return false;
  spPending = { context, track };
  native.spotifyPlayHere(context || '', track || '');
  setStatus('> Starting Spotify in the background...');
  return true;
}
function cannotPlayHere(context, track, why) {
  playInSpotifyApp(context, track);
  setStatus(why === 'listener' || !perms.listener
    ? '> Opened Spotify. To play without leaving Music Mode, turn on NOW_PLAYING (the yellow note at the top).'
    : why === 'notqueued' ? '> NO INTERNET // Spotify only lets other apps switch songs in what it already has queued. Press play on this playlist once, come back, and its songs switch right here.'
    : '> Opened Spotify: press play there.');
}
handlers.spPlayed = (r) => {
  const p = spPending; spPending = null;
  if (r && r.ok) { setStatus(navigator.onLine ? '> PLAYING IN SPOTIFY' : '> PLAYING IN SPOTIFY // NO INTERNET'); return; }
  if (p) cannotPlayHere(p.context, p.track, r && r.why);
};
async function spotifyPlay(context, track, mode) {
  // OFFLINE MODE still sends this one tiny command when there's internet: Spotify then plays your downloads
  if (!navigator.onLine) { if (!playHere(context, track)) cannotPlayHere(context, track); return; }
  if (!sp.scope('user-modify-playback-state')) { setStatus('! Playing from Music Mode needs one more Spotify permission: press CONNECT again, then Agree.'); libView = null; render(recentItems(), { setup: true }); return; }
  setStatus('> Starting playback...');
  try {
    let dev = await sp.device();
    if (!dev) {
      // Spotify isn't running: start it in the background (no app switch) and wait for it to show up
      setStatus('> Waking Spotify in the background...');
      native && native.spotifyWake && native.spotifyWake();
      for (let i = 0; i < 12 && !dev; i++) { await sleep(700); dev = await sp.device(); }
    }
    if (!dev) { if (!playHere(context, track)) cannotPlayHere(context, track); return; }
    const body = {};
    if (context === 'liked') {
      let uris = (offMode() && plCache.liked ? plCache.liked.tracks : (await sp.playlistTracks('liked')).tracks).map((t) => t.uri).slice(0, 300);
      if (!uris.length) throw new SpotifyError('No liked songs to play.');
      if (mode === 'shuffle') uris = shuffled(uris);
      body.uris = uris; if (uris.includes(track)) body.offset = { uri: track };
    } else if (context) {
      body.context_uri = context;
      if (track) body.offset = { uri: track };
      else if (mode === 'all') body.offset = { position: 0 };
      else if (mode === 'shuffle') { const n = parseInt((plInfo[context] || {}).total, 10); if (n > 1) body.offset = { position: Math.floor(Math.random() * n) }; }
    }
    else body.uris = [track];
    await sp.api('PUT', '/me/player/play' + (dev.is_active ? '' : '?device_id=' + dev.id), body);
    // SHUFFLE turns Spotify's shuffle on, PLAY ALL turns it off (songs in order)
    if (mode) { try { await sp.api('PUT', `/me/player/shuffle?state=${mode === 'shuffle'}&device_id=${dev.id}`); } catch (e) {} }
    if (mode === 'shuffle') { setStatus('> SHUFFLE // PLAYING ON ' + String(dev.name || '').toUpperCase()); return; }
    setStatus('> PLAYING ON ' + String(dev.name || '').toUpperCase());
  } catch (e) {
    const noNet = !navigator.onLine || e.code === 0 || /no connection|unable to resolve|failed to connect|timeout|timed out/i.test(e.message || '');
    if (noNet || /premium/i.test(e.message)) { if (playHere(context, track)) return; }
    if (noNet) return cannotPlayHere(context, track);
    setStatus(/premium/i.test(e.message) ? '! Spotify only lets apps start playback for Premium accounts.' : '! Spotify: ' + e.message);
  }
}

// linking (PKCE: no secret is stored)
function b64url(bytes) { let s = ''; bytes.forEach((b) => { s += String.fromCharCode(b); }); return btoa(s).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, ''); }
function setupStatus(t) { $('setupStatus').textContent = t || ''; $('setupStatus').style.color = /^!/.test(t || '') ? '#FF003C' : '#00F0FF'; }
function spConnect() {
  const cid = ($('cid').value || '').trim() || pref.get('spClientId');
  if (!/^[0-9a-fA-F]{32}$/.test(cid)) { setupStatus('! Paste the 32-character Client ID from your Spotify app.'); render(recentItems(), { setup: true }); return; }
  pref.set('spClientId', cid);
  const verifier = b64url(crypto.getRandomValues(new Uint8Array(48)));
  const state = b64url(crypto.getRandomValues(new Uint8Array(16)));
  pref.set('spVerifier', verifier); pref.set('spState', state);
  const q = new URLSearchParams({ client_id: cid, response_type: 'code', redirect_uri: REDIRECT, code_challenge_method: 'S256',
    code_challenge: native.sha256(verifier), state, scope: SCOPES, show_dialog: 'true' });
  native.open('https://accounts.spotify.com/authorize?' + q.toString());
  setupStatus('> Log in to Spotify in your browser and press Agree. You\'ll come back here.');
}
handlers.spotifyCode = async (d) => {
  if (native) native.takeCallback();   // handled now; don't handle it again on the next start
  if (!d || (!d.code && !d.error)) return;
  if (d.state !== pref.get('spState')) { setupStatus('! Login answer did not match. Press CONNECT to try again.'); return; }
  pref.set('spState', '');
  if (!d.code) { setupStatus(`! Spotify said: ${d.error || 'no'}. Press CONNECT to try again.`); return; }
  setupStatus('> Finishing...');
  try {
    await sp.postToken({ grant_type: 'authorization_code', code: d.code, redirect_uri: REDIRECT, client_id: pref.get('spClientId'), code_verifier: pref.get('spVerifier') });
    pref.set('spVerifier', '');
    setupStatus(''); spCache = null; setStatus('> SPOTIFY LINKED');
    openTab('spotify', true);
  } catch (e) { setupStatus('! Could not finish linking: ' + e.message); }
};
window.addEventListener('online', () => { if (!offMode() && spOffline && tab === 'spotify') { spOffline = false; showSpotify(true); } });
$('connect').onclick = spConnect;
$('dash').onclick = () => native && native.open('https://developer.spotify.com/dashboard');
$('cid').value = pref.get('spClientId');

// ------------------------------------------------------------------ taps on list items
function activate(t) {
  if (!t) return;
  if (t === 'ask-audio') native && native.askAudio();
  else if (t === 'local-all') playLocal(localShown, 0);
  else if (t === 'local-shuffle') playLocal(shuffled(localShown), 0);
  else if (t.startsWith('local:')) playLocal(localShown, +t.slice(6));
  else if (t === 'sp-connect') spConnect();
  else if (t === 'sp-disconnect') { pref.set('spRefresh', ''); pref.set('spScope', ''); sp.token = null; spCache = null; libView = null;
    store.set('spLib', null); Object.keys(plCache).forEach((k) => delete plCache[k]); store.set('spPlaylists', {}); showSpotify(); }
  else if (t === 'back') { libView = null; setStatus(''); showSpotify(); }
  else if (t.startsWith('view:')) { libView = t.slice(5); setStatus(''); showSpotify(); }
  else if (t.startsWith('play:')) { const i = t.indexOf('|'); const tr = t.slice(i + 1); spotifyPlay(t.slice(5, i), tr, tr ? undefined : 'all'); }
  else if (t.startsWith('shuffle:')) spotifyShuffle(t.slice(8));
  else if (t.startsWith('find:')) { const i = t.indexOf('|'); const ti = t.slice(5, i), ar = t.slice(i + 1); spotifySearch(`${ti} ${ar}`, ti, ar); }
  else if (t.startsWith('spotify:')) native && native.open(t);
  else if (/^https:\/\/(www\.|m\.|music\.)?youtube\.com\/|^https:\/\/youtu\.be\//.test(t)) openYt(t);
  else native && native.open(t);
}
function openYt(url) {
  const m = /(?:[?&]v=|\/shorts\/|youtu\.be\/)([\w-]{11})/.exec(url);
  if (m && !/music\.youtube/.test(url)) url = 'https://m.youtube.com/watch?v=' + m[1];
  native && native.openYouTube(url);
}

// SHUFFLE on a playlist: start on a random song with Spotify's shuffle on
function shuffled(a) { const s = a.slice(); for (let i = s.length - 1; i > 0; i--) { const j = Math.floor(Math.random() * (i + 1)); [s[i], s[j]] = [s[j], s[i]]; } return s; }
function spotifyShuffle(uri) {
  const tracks = (plCache[uri] || {}).tracks || [];
  const pick = tracks.length ? tracks[Math.floor(Math.random() * tracks.length)].uri : '';
  spotifyPlay(uri, pick, 'shuffle');
}

// ------------------------------------------------------------------ Spotify search, played without leaving Music Mode
// every saved song, with the playlist it's in (so Spotify can play it from its downloads)
function savedSongs() {
  const out = [], seen = new Set();
  Object.keys(plCache).forEach((uri) => (plCache[uri].tracks || []).forEach((t) => { if (!seen.has(t.uri)) { seen.add(t.uri); out.push({ t, context: uri }); } }));
  ((spCache || {}).rec || {}).items && spCache.rec.items.forEach((it) => { const t = it.track; if (t && !seen.has(t.uri)) { seen.add(t.uri); out.push({ t, context: '' }); } });
  return out;
}
const norm = (x) => String(x || '').toLowerCase().normalize('NFD').replace(/[^a-z0-9 ]/g, ' ').replace(/ +/g, ' ').trim();
function songItem(t, context) {
  const imgs = ((t.album || {}).images) || [];
  return { kind: 'item', title: t.name, sub: `${(t.artists || []).map((a) => a.name).join(', ')} // ${fmt((t.duration_ms || 0) / 1000)}`,
    img: imgs.length ? imgs[imgs.length - 1].url : '', target: `play:${context || ''}|${t.uri}` };
}
function findSaved(q) {
  const words = norm(q).split(' ').filter(Boolean);
  return savedSongs().filter(({ t }) => { const h = norm(t.name + ' ' + (t.artists || []).map((a) => a.name).join(' ')); return words.every((w) => h.includes(w)); });
}
async function spotifySearch(q, title, artist, noNet) {
  if (!sp.linked()) { native && native.open('spotify:search:' + encodeURIComponent(q)); return; }
  if (tab !== 'spotify') openTab('spotify');
  libView = null;
  const back = { kind: 'buttons', buttons: [{ text: '< BACK', target: 'back', style: 'back' }] };
  let found = findSaved(q);
  if (title) found = found.filter(({ t }) => norm(t.name) === norm(title)).concat(found.filter(({ t }) => norm(t.name) !== norm(title)));
  if (noNet || isOffline()) {
    const items = [back, { kind: 'header', text: `SAVED_SONGS [${found.length}]` }];
    if (!found.length) items.push({ kind: 'note', text: 'No saved song matches. Offline, Music Mode searches the playlists you opened while online.' });
    found.slice(0, 50).forEach(({ t, context }) => items.push(songItem(t, context)));
    render(items);
    if (found.length) spotifyPlay(found[0].context, found[0].t.uri);
    return;
  }
  render([back, { kind: 'note', text: '> Searching Spotify...' }]);
  try {
    const r = await sp.api('GET', '/search?type=track&limit=10&q=' + encodeURIComponent(title ? `track:${title} ${artist ? 'artist:' + artist : ''}` : q));
    const tracks = (((r || {}).tracks || {}).items || []).filter((t) => t && t.uri);
    const items = [back, { kind: 'header', text: `RESULTS [${tracks.length}]` }];
    if (!tracks.length) items.push({ kind: 'note', text: 'Nothing found.' });
    tracks.forEach((t) => items.push(songItem(t, '')));
    render(items);
    if (tracks.length) spotifyPlay('', tracks[0].uri);
  } catch (e) {
    if (offlineErr(e)) return spotifySearch(q, title, artist, true);
    render([back, { kind: 'note', text: '! Spotify search: ' + e.message }]);
  }
}

// ------------------------------------------------------------------ quick links and search
document.querySelectorAll('.ql').forEach((b) => b.addEventListener('click', () => {
  const q = b.dataset.q;
  if (q === 'spotify') native && native.open('spotify:');
  else if (q === 'youtube') native && native.openYouTube('https://m.youtube.com');
  else if (q === 'tiktok') native && native.openYouTube('https://www.tiktok.com/foryou');
  else native && native.openYouTube('https://music.youtube.com');
}));
async function search(where) {
  const q = $('q').value.trim(); if (!q) return;
  $('q').value = ''; $('q').blur();
  if (where === 'spotify') spotifySearch(q);
  else if (where === 'tiktok') native && native.openYouTube('https://www.tiktok.com/search?q=' + encodeURIComponent(q));
  else if (where === 'ytmusic') native && native.openYouTube('https://music.youtube.com/search?q=' + encodeURIComponent(q));
  else {
    // play the top result straight away, like on the PC
    try {
      const r = await http('GET', 'https://www.youtube.com/results?search_query=' + encodeURIComponent(q), { 'User-Agent': UA, 'Accept-Language': 'en' });
      const m = /"videoId":"([\w-]{11})"/.exec(r.body || '');
      native.openYouTube(m ? 'https://m.youtube.com/watch?v=' + m[1] : 'https://m.youtube.com/results?search_query=' + encodeURIComponent(q));
    } catch (e) { native && native.openYouTube('https://m.youtube.com/results?search_query=' + encodeURIComponent(q)); }
  }
}
$('search').addEventListener('submit', (e) => { e.preventDefault(); search('spotify'); });
document.querySelectorAll('[data-s]').forEach((b) => b.addEventListener('click', () => search(b.dataset.s)));

// ------------------------------------------------------------------ start
if (native) { try { perms = JSON.parse(native.perms()); } catch (e) {} }
drawPerms();
drawOff();
openTab(tab);
if (native) { const cb = native.takeCallback(); if (cb) handlers.spotifyCode(JSON.parse(cb)); }

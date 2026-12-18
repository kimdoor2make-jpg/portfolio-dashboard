// 말메모 컴퓨터용 화면. 저장은 이 브라우저 안(localStorage)에만 하고 네트워크는 쓰지 않는다.
(() => {
  'use strict';
  const $ = (id) => document.getElementById(id);
  const el = (tag, props = {}, ...children) => {
    const node = Object.assign(document.createElement(tag), props);
    for (const c of children) if (c != null) node.append(c);
    return node;
  };

  const CATEGORY_COLORS = {
    WORK: '#3F6FD9', APPOINTMENT: '#8E5BD6', TODO: '#1E9E8A', SHOPPING: '#E08A1E', MONEY: '#4C9F38',
    HEALTH: '#D9534F', STUDY: '#2A9BC7', IDEA: '#C9A400', NOTE: '#7A7F87',
  };
  const LEAD_OPTIONS = [[0, '정시에'], [10, '10분 전'], [30, '30분 전'], [60, '1시간 전']];
  const SYNC_FIELDS = ['uid', 'text', 'createdAt', 'updatedAt', 'category', 'eventAt', 'allDay', 'alarmOn', 'repeat', 'deleted'];

  // ---- 저장 ---------------------------------------------------------------
  const load = (key, fallback) => {
    try { return JSON.parse(localStorage.getItem(key)) ?? fallback; } catch (e) { return fallback; }
  };
  /** 지운 기록(deleted)도 연동을 위해 남겨 둔다. */
  let memos = load('malmemo.memos', []);
  let settings = load('malmemo.settings', { lead: 0 });
  let fired = load('malmemo.fired', {}); // uid → 마지막으로 알린 회차
  const saveMemos = () => localStorage.setItem('malmemo.memos', JSON.stringify(memos));
  const saveSettings = () => localStorage.setItem('malmemo.settings', JSON.stringify(settings));
  const saveFired = () => localStorage.setItem('malmemo.fired', JSON.stringify(fired));
  const live = () => memos.filter((m) => !m.deleted);
  const newUid = () => (crypto.randomUUID ? crypto.randomUUID()
    : 'xxxxxxxx-xxxx-4xxx-8xxx-xxxxxxxxxxxx'.replace(/x/g, () => Math.floor(Math.random() * 16).toString(16)));

  function normalizeMemo(m) {
    return {
      uid: String(m.uid), text: String(m.text ?? ''), createdAt: Number(m.createdAt) || 0, updatedAt: Number(m.updatedAt) || 0,
      category: Engine.CATEGORIES[m.category] ? m.category : 'NOTE',
      eventAt: m.eventAt == null ? null : Number(m.eventAt), allDay: !!m.allDay, alarmOn: m.alarmOn !== false,
      repeat: Engine.REPEATS[m.repeat] ? m.repeat : 'NONE', deleted: !!m.deleted,
    };
  }
  const serialize = (list) => JSON.stringify({
    app: 'malmemo', version: 1,
    memos: list.map((m) => Object.fromEntries(SYNC_FIELDS.map((f) => [f, m[f] ?? null]))),
  }, null, 1);
  /** 연동 파일 내용을 읽는다. 빈 파일은 빈 목록. 알아볼 수 없는 내용이면 예외. */
  function deserialize(text) {
    if (!text.trim()) return [];
    const data = JSON.parse(text);
    if (!data || data.app !== 'malmemo' || !Array.isArray(data.memos)) throw new Error('말메모 연동 파일이 아닙니다.');
    return data.memos.filter((m) => m && m.uid).map(normalizeMemo);
  }

  // ---- 날짜 표시 ----------------------------------------------------------
  const fmtDay = new Intl.DateTimeFormat('ko-KR', { month: 'long', day: 'numeric', weekday: 'long' });
  const fmtDayYear = new Intl.DateTimeFormat('ko-KR', { year: 'numeric', month: 'long', day: 'numeric', weekday: 'long' });
  const fmtShort = new Intl.DateTimeFormat('ko-KR', { month: 'long', day: 'numeric', weekday: 'short' });
  const fmtTime = new Intl.DateTimeFormat('ko-KR', { hour: 'numeric', minute: '2-digit', hour12: true });
  const dayDiff = (ms, nowMs) => Math.round((Engine.startOfDay(ms) - Engine.startOfDay(nowMs)) / 86400000);
  function formatDay(ms, nowMs) {
    const d = new Date(ms);
    const base = (d.getFullYear() === new Date(nowMs).getFullYear() ? fmtDay : fmtDayYear).format(d);
    const diff = dayDiff(ms, nowMs);
    return diff === 0 ? `오늘 · ${base}` : diff === 1 ? `내일 · ${base}` : diff === -1 ? `어제 · ${base}` : base;
  }
  const formatEvent = (ms, allDay) => `${fmtShort.format(new Date(ms))} ${allDay ? '하루 종일' : fmtTime.format(new Date(ms))}`;
  const formatSchedule = (ms, allDay, repeat) =>
    (repeat && repeat !== 'NONE' ? `🔁 ${Engine.REPEATS[repeat]} · ` : '') + formatEvent(ms, allDay);
  const pad = (n) => String(n).padStart(2, '0');
  const toDateInput = (ms) => { const d = new Date(ms); return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`; };
  const toTimeInput = (ms) => { const d = new Date(ms); return `${pad(d.getHours())}:${pad(d.getMinutes())}`; };

  // ---- 목록 그리기 --------------------------------------------------------
  let tab = 'timeline';
  let filter = null;

  function card(memo, nowMs, { showCreated = true, past = false } = {}) {
    const at = Engine.displayEventAt(memo, nowMs);
    const pill = el('span', { className: 'pill', textContent: Engine.CATEGORIES[memo.category] });
    pill.style.background = CATEGORY_COLORS[memo.category] + '33';
    return el('button', { className: 'card' + (past ? ' past' : ''), onclick: () => openEdit(memo.uid) },
      el('div', { className: 'text', textContent: memo.text }),
      at != null ? el('div', { className: 'when', textContent: `📅 ${formatSchedule(at, memo.allDay, memo.repeat)}${memo.alarmOn ? '  🔔' : ''}` }) : null,
      el('div', { className: 'meta' }, pill, showCreated ? el('span', { textContent: fmtTime.format(new Date(memo.createdAt)) }) : null),
    );
  }
  const dayHeader = (title, badge) => el('div', { className: 'day' }, el('span', { textContent: title }), badge ? el('span', { textContent: badge }) : null);

  function render() {
    const nowMs = Date.now();
    const list = $('list');
    list.replaceChildren();
    document.querySelectorAll('.tab').forEach((t) => t.classList.toggle('on', t.dataset.tab === tab));
    const all = live().sort((a, b) => b.createdAt - a.createdAt);

    if (tab === 'timeline') {
      if (!all.length) {
        list.append(el('div', { className: 'empty', textContent: '아직 기록이 없습니다.\n아래에 메모를 써 보세요.\n\n예) 내일 오후 3시에 치과 예약' }));
        return;
      }
      const categories = Object.keys(Engine.CATEGORIES).filter((c) => all.some((m) => m.category === c));
      if (filter && !categories.includes(filter)) filter = null;
      if (categories.length > 1) {
        const chips = el('div', { className: 'chips' });
        chips.append(el('button', { className: 'chip' + (filter ? '' : ' on'), textContent: '전체', onclick: () => { filter = null; render(); } }));
        for (const c of categories) {
          chips.append(el('button', {
            className: 'chip' + (filter === c ? ' on' : ''), textContent: Engine.CATEGORIES[c],
            onclick: () => { filter = filter === c ? null : c; render(); },
          }));
        }
        list.append(chips);
      }
      let lastDay = null;
      for (const memo of all.filter((m) => !filter || m.category === filter)) {
        const day = Engine.startOfDay(memo.createdAt);
        if (day !== lastDay) { list.append(dayHeader(formatDay(memo.createdAt, nowMs))); lastDay = day; }
        list.append(card(memo, nowMs));
      }
      return;
    }

    const events = all.map((m) => [m, Engine.displayEventAt(m, nowMs)]).filter(([, at]) => at != null);
    if (!events.length) {
      list.append(el('div', { className: 'empty', textContent: '아직 일정이 없습니다.\n날짜나 시간이 들어간 문장을 기록하면\n여기에 일정이 자동으로 생깁니다.' }));
      return;
    }
    const upcoming = events.filter(([m]) => Engine.isUpcoming(m, nowMs)).sort((a, b) => a[1] - b[1]);
    const past = events.filter(([m]) => !Engine.isUpcoming(m, nowMs)).sort((a, b) => b[1] - a[1]);
    if (!upcoming.length) list.append(el('div', { className: 'empty', textContent: '다가오는 일정이 없습니다.' }));
    let lastDay = null;
    for (const [memo, at] of upcoming) {
      const day = Engine.startOfDay(at);
      if (day !== lastDay) {
        const diff = dayDiff(at, nowMs);
        list.append(dayHeader(formatDay(at, nowMs), diff > 1 ? `D-${diff}` : null));
        lastDay = day;
      }
      list.append(card(memo, nowMs, { showCreated: false }));
    }
    if (past.length) {
      list.append(dayHeader('지난 일정'));
      for (const [memo] of past) list.append(card(memo, nowMs, { showCreated: false, past: true }));
    }
  }

  // ---- 기록 추가·수정·삭제 -------------------------------------------------
  function changed() {
    saveMemos();
    render();
    scheduleSync();
  }

  function addMemo(text) {
    const now = Date.now();
    const result = Engine.analyze(text, now);
    memos.push({
      uid: newUid(), text: text.trim(), createdAt: now, updatedAt: now, category: result.category,
      eventAt: result.eventAt, allDay: result.allDay, alarmOn: true, repeat: result.repeat, deleted: false,
    });
    changed();
  }

  let editing = null; // { uid, category, date, time, repeat } 편집 중인 값
  function openEdit(uid) {
    const memo = memos.find((m) => m.uid === uid);
    if (!memo) return;
    editing = { uid, createdAt: memo.createdAt, category: memo.category };
    $('editText').value = memo.text;
    $('editDate').value = memo.eventAt != null ? toDateInput(memo.eventAt) : '';
    $('editTime').value = memo.eventAt != null && !memo.allDay ? toTimeInput(memo.eventAt) : '';
    $('editRepeat').value = memo.repeat;
    $('editAlarm').checked = memo.alarmOn;
    renderEdit();
    $('editDialog').showModal();
  }
  function editEvent() {
    const date = $('editDate').value;
    if (!date) return { eventAt: null, allDay: false };
    const time = $('editTime').value;
    const [y, mo, d] = date.split('-').map(Number);
    const [h, mi] = time ? time.split(':').map(Number) : [0, 0];
    return { eventAt: new Date(y, mo - 1, d, h, mi).getTime(), allDay: !time };
  }
  function renderEdit() {
    const chips = $('editCategories');
    chips.replaceChildren();
    for (const [key, label] of Object.entries(Engine.CATEGORIES)) {
      chips.append(el('button', {
        className: 'chip' + (editing.category === key ? ' on' : ''), textContent: label,
        onclick: () => { editing.category = key; renderEdit(); },
      }));
    }
    const { eventAt, allDay } = editEvent();
    $('editWhen').textContent = eventAt != null ? formatSchedule(eventAt, allDay, $('editRepeat').value) : '일정 없음';
    $('editRepeat').disabled = eventAt == null;
    $('editAlarm').disabled = eventAt == null;
    $('editAllDay').hidden = !$('editTime').value;
    $('editNoEvent').hidden = eventAt == null;
  }

  // ---- 입력 막대 ----------------------------------------------------------
  let notice = null;
  let listening = false;
  function renderStatus() {
    const text = $('input').value;
    const status = $('status');
    status.classList.toggle('err', !!notice && !listening);
    if (notice && !listening) status.textContent = notice;
    else if (text.trim()) {
      const r = Engine.analyze(text);
      status.textContent = `자동 분류: ${Engine.CATEGORIES[r.category]}` +
        (r.eventAt != null ? `  ·  📅 ${formatSchedule(r.eventAt, r.allDay, r.repeat)} 🔔` : '');
    } else status.textContent = '';
    if (listening) status.textContent = '🔴 듣는 중 · 마이크를 다시 누를 때까지 계속 받아 적습니다' + (status.textContent ? '   ' + status.textContent : '');
    $('saveBtn').disabled = !text.trim();
    $('micBtn').classList.toggle('rec', listening);
  }
  function submit() {
    const text = $('input').value;
    if (!text.trim()) return;
    addMemo(text);
    $('input').value = '';
    notice = null;
    resetSpeech(); // 마이크가 켜져 있으면 그대로 두고 다음 기록을 이어서 받는다
    autosize();
    renderStatus();
  }
  function autosize() {
    const input = $('input');
    input.style.height = 'auto';
    input.style.height = Math.min(input.scrollHeight + 2, 140) + 'px';
  }

  // 말로 입력: 브라우저가 지원할 때만 보인다. (브라우저 음성 인식은 대개 인터넷이 필요하다.)
  // 마이크는 한 번 켜면 다시 누를 때까지 켜져 있다. 말이 끊겨 브라우저가 듣기를 끝내면 곧바로 다시 듣는다.
  const SpeechRecognition = window.SpeechRecognition || window.webkitSpeechRecognition;
  let recognition = null;
  let spokenBase = '';   // 이미 확정된 글
  let sessionFinal = ''; // 지금 듣는 회차에서 확정된 말
  let quickEnds = 0;
  let sessionStartedAt = 0;
  const joinSpoken = (a, b) => (a && b ? `${a} ${b}` : a || b);

  function listenOnce() {
    recognition = new SpeechRecognition();
    recognition.lang = 'ko-KR';
    recognition.interimResults = true;
    recognition.continuous = true;
    sessionFinal = '';
    sessionStartedAt = Date.now();
    const mine = recognition;
    recognition.onresult = (e) => {
      if (mine !== recognition) return;
      let finals = '';
      let interim = '';
      for (const r of e.results) (r.isFinal ? (finals += r[0].transcript) : (interim += r[0].transcript));
      sessionFinal = finals.trim();
      $('input').value = joinSpoken(spokenBase, joinSpoken(sessionFinal, interim.trim()));
      autosize();
      renderStatus();
    };
    recognition.onerror = (e) => {
      if (mine !== recognition) return;
      if (e.error === 'no-speech' || e.error === 'aborted') return; // 말이 없었을 뿐: 계속 듣는다
      listening = false;
      notice = e.error === 'not-allowed' || e.error === 'service-not-allowed' ? '말로 입력하려면 마이크 권한을 허용해 주세요.'
        : e.error === 'network' ? '이 브라우저의 음성 인식은 인터넷이 필요합니다. 글로 입력해 주세요.'
          : e.error === 'audio-capture' ? '마이크를 찾을 수 없습니다.' : `음성 인식에 실패했습니다. (${e.error})`;
    };
    recognition.onend = () => {
      if (mine !== recognition) return;
      spokenBase = $('input').value.trim();
      // 켜자마자 끝나기를 되풀이하면 그만둔다.
      quickEnds = Date.now() - sessionStartedAt < 500 ? quickEnds + 1 : 0;
      if (listening && quickEnds > 5) { listening = false; notice = '음성 인식을 이어 갈 수 없습니다. 잠시 뒤 다시 눌러 주세요.'; }
      if (listening) setTimeout(() => { if (listening && mine === recognition) startSession(); }, 150);
      renderStatus();
    };
    recognition.start();
  }
  function startSession() {
    try { listenOnce(); } catch (e) { listening = false; notice = '음성 인식을 시작하지 못했습니다.'; renderStatus(); }
  }
  function toggleMic() {
    if (listening) {
      // 누르는 즉시 끈다. 말하던 부분은 마저 받아 적는다.
      listening = false;
      try { recognition.stop(); } catch (e) { /* 이미 끝남 */ }
      renderStatus();
      return;
    }
    spokenBase = $('input').value.trim();
    notice = null;
    quickEnds = 0;
    listening = true;
    renderStatus();
    startSession();
  }
  /** 저장했거나 손으로 고쳤을 때: 듣던 말이 다음 기록에 섞이지 않게 새로 듣는다. */
  function resetSpeech() {
    spokenBase = $('input').value.trim();
    if (!recognition) return;
    const old = recognition;
    recognition = null;
    try { old.abort(); } catch (e) { /* 이미 끝남 */ }
    if (listening) startSession();
  }

  // ---- 알람 ---------------------------------------------------------------
  // 이 페이지가 열려 있는 동안에만 울린다.
  let lastTick = Date.now();
  function beep() {
    try {
      const ctx = new (window.AudioContext || window.webkitAudioContext)();
      [0, 0.25, 0.5].forEach((t) => {
        const osc = ctx.createOscillator();
        const gain = ctx.createGain();
        osc.frequency.value = 880;
        gain.gain.setValueAtTime(0.2, ctx.currentTime + t);
        gain.gain.exponentialRampToValueAtTime(0.001, ctx.currentTime + t + 0.2);
        osc.connect(gain).connect(ctx.destination);
        osc.start(ctx.currentTime + t);
        osc.stop(ctx.currentTime + t + 0.2);
      });
    } catch (e) { /* 소리를 낼 수 없으면 화면 알림만 */ }
  }
  function fire(memo, occurrence) {
    const title = formatSchedule(occurrence, memo.allDay, memo.repeat);
    const box = el('div', { className: 'alert' },
      el('div', {}, el('b', { textContent: `⏰ ${title}` }), el('span', { textContent: memo.text })));
    box.append(el('button', { textContent: '확인', onclick: () => box.remove() }));
    $('alerts').append(box);
    beep();
    if ('Notification' in window && Notification.permission === 'granted') {
      try { new Notification(title, { body: memo.text, tag: memo.uid }); } catch (e) { /* 화면 알림으로 충분 */ }
    }
  }
  function tick() {
    const now = Date.now();
    let any = false;
    for (const memo of live()) {
      const next = Engine.nextAlarm(memo, settings.lead, lastTick, fired[memo.uid] ?? null);
      if (next && next.triggerAt <= now) {
        fire(memo, next.occurrence);
        fired[memo.uid] = next.occurrence;
        any = true;
      }
    }
    lastTick = now;
    if (any) { saveFired(); render(); }
  }

  // ---- 휴대폰과 연동 (연동 파일) -------------------------------------------
  // 두 기기가 같은 파일 하나를 읽고 쓴다. 파일을 두 기기에 나르는 일은 구글 드라이브 같은 폴더 동기화가 맡는다.
  const canPickFiles = 'showOpenFilePicker' in window;
  let syncHandle = null;
  let syncState = { status: 'off', message: '' }; // off | ok | permission | error
  let syncing = false;
  let syncAgain = false;
  let syncTimer = null;

  const idb = () => new Promise((resolve, reject) => {
    const req = indexedDB.open('malmemo', 1);
    req.onupgradeneeded = () => req.result.createObjectStore('kv');
    req.onsuccess = () => resolve(req.result);
    req.onerror = () => reject(req.error);
  });
  const idbDo = async (mode, fn) => {
    const db = await idb();
    return new Promise((resolve, reject) => {
      const req = fn(db.transaction('kv', mode).objectStore('kv'));
      req.onsuccess = () => resolve(req.result);
      req.onerror = () => reject(req.error);
    });
  };

  function renderSync() {
    const top = $('syncState');
    top.classList.toggle('warn', syncState.status === 'permission' || syncState.status === 'error');
    top.textContent = { off: '', ok: '🔄 연동 중', permission: '⚠ 연동 파일 다시 연결 필요', error: '⚠ 연동 오류' }[syncState.status];
    top.style.cursor = syncState.status === 'permission' ? 'pointer' : '';
    $('syncInfo').textContent = !canPickFiles
      ? '이 브라우저는 자동 연동을 지원하지 않습니다. Chrome 이나 Edge 에서 열거나, 아래 "직접 옮기기"를 쓰세요.'
      : syncHandle ? `연동 파일: ${syncHandle.name}${syncState.message ? ' — ' + syncState.message : ''}` : '연동 꺼짐';
    $('syncOpen').hidden = $('syncNew').hidden = !canPickFiles;
    $('syncNow').hidden = $('syncOff').hidden = !syncHandle;
  }

  async function syncNow(askPermission = false) {
    if (!syncHandle) return;
    if (syncing) { syncAgain = true; return; }
    syncing = true;
    try {
      const opts = { mode: 'readwrite' };
      let permission = await syncHandle.queryPermission(opts);
      if (permission !== 'granted' && askPermission) permission = await syncHandle.requestPermission(opts);
      if (permission !== 'granted') {
        syncState = { status: 'permission', message: '브라우저를 다시 열면 한 번 눌러 연결해야 합니다.' };
        return;
      }
      const text = await (await syncHandle.getFile()).text();
      const remote = deserialize(text); // 알아볼 수 없는 파일이면 여기서 멈추고 덮어쓰지 않는다.
      const merged = Engine.merge(memos, remote);
      if (merged.changed) {
        memos = merged.memos;
        saveMemos();
        render();
      }
      const key = (list) => list.map((m) => `${m.uid}:${m.updatedAt}`).sort().join('|');
      if (key(remote) !== key(memos)) {
        const writable = await syncHandle.createWritable();
        await writable.write(serialize(memos));
        await writable.close();
      }
      syncState = { status: 'ok', message: `마지막 연동 ${fmtTime.format(new Date())}` };
    } catch (e) {
      syncState = { status: 'error', message: e.message || String(e) };
    } finally {
      syncing = false;
      renderSync();
      if (syncAgain) { syncAgain = false; syncNow(); }
    }
  }
  function scheduleSync() {
    clearTimeout(syncTimer);
    syncTimer = setTimeout(() => syncNow(), 600);
  }
  async function connect(picker) {
    try {
      const picked = await picker();
      syncHandle = Array.isArray(picked) ? picked[0] : picked;
      await idbDo('readwrite', (s) => s.put(syncHandle, 'sync'));
      await syncNow(true);
    } catch (e) {
      if (e.name !== 'AbortError') { syncState = { status: 'error', message: e.message || String(e) }; renderSync(); }
    }
  }
  const fileTypes = [{ description: '말메모 연동 파일', accept: { 'application/json': ['.json'] } }];

  function importText(text) {
    const merged = Engine.merge(memos, deserialize(text));
    memos = merged.memos;
    changed();
    return merged.changed;
  }

  // ---- 설정 창 ------------------------------------------------------------
  function renderNotify() {
    const supported = 'Notification' in window;
    const state = supported ? Notification.permission : 'unsupported';
    $('notifyInfo').textContent = '알람은 이 페이지가 열려 있는 동안에만 울립니다. ' + ({
      granted: '화면 알림과 소리, 윈도우/맥 알림으로 알려 드립니다.',
      denied: '브라우저 알림이 차단되어 있어, 페이지 안의 알림과 소리로만 알려 드립니다.',
      default: '브라우저 알림을 허용하면 다른 창을 보고 있을 때도 알려 드립니다.',
      unsupported: '이 브라우저는 시스템 알림을 지원하지 않아 페이지 안에서만 알려 드립니다.',
    })[state];
    $('notifyBtn').hidden = state !== 'default';
  }

  // ---- 이벤트 연결 --------------------------------------------------------
  document.querySelectorAll('.tab').forEach((t) => t.addEventListener('click', () => { tab = t.dataset.tab; render(); }));
  $('input').addEventListener('input', () => { notice = null; resetSpeech(); autosize(); renderStatus(); });
  $('input').addEventListener('keydown', (e) => {
    if (e.key === 'Enter' && !e.shiftKey && !e.isComposing) { e.preventDefault(); submit(); }
  });
  $('saveBtn').addEventListener('click', submit);
  if (SpeechRecognition) { $('micBtn').hidden = false; $('micBtn').addEventListener('click', toggleMic); }

  for (const [key, label] of Object.entries(Engine.REPEATS)) $('editRepeat').append(el('option', { value: key, textContent: label }));
  ['editDate', 'editTime', 'editRepeat'].forEach((id) => $(id).addEventListener('input', renderEdit));
  $('editAllDay').addEventListener('click', () => { $('editTime').value = ''; renderEdit(); });
  $('editNoEvent').addEventListener('click', () => { $('editDate').value = ''; $('editTime').value = ''; $('editRepeat').value = 'NONE'; renderEdit(); });
  $('editTime').addEventListener('change', () => { if ($('editTime').value && !$('editDate').value) $('editDate').value = toDateInput(Date.now()); renderEdit(); });
  $('editReanalyze').addEventListener('click', () => {
    // 메모를 쓴 시점을 기준으로 다시 읽는다. ("내일" = 쓴 날의 다음 날)
    const r = Engine.analyze($('editText').value, editing.createdAt);
    editing.category = r.category;
    $('editDate').value = r.eventAt != null ? toDateInput(r.eventAt) : '';
    $('editTime').value = r.eventAt != null && !r.allDay ? toTimeInput(r.eventAt) : '';
    $('editRepeat').value = r.repeat;
    renderEdit();
  });
  $('editCancel').addEventListener('click', () => $('editDialog').close());
  $('editSave').addEventListener('click', () => {
    const memo = memos.find((m) => m.uid === editing.uid);
    const text = $('editText').value.trim();
    if (!memo || !text) return;
    const { eventAt, allDay } = editEvent();
    Object.assign(memo, {
      text, category: editing.category, eventAt, allDay, alarmOn: $('editAlarm').checked,
      repeat: eventAt == null ? 'NONE' : $('editRepeat').value, updatedAt: Date.now(),
    });
    delete fired[memo.uid];
    saveFired();
    $('editDialog').close();
    changed();
  });
  $('editDelete').addEventListener('click', () => {
    if (!confirm('이 기록을 지울까요? 지운 기록은 되돌릴 수 없습니다.')) return;
    const memo = memos.find((m) => m.uid === editing.uid);
    // 내용은 비우고 "지움" 표시만 남겨, 연동된 다른 기기에서도 지워지게 한다.
    if (memo) Object.assign(memo, { deleted: true, text: '', eventAt: null, allDay: false, repeat: 'NONE', updatedAt: Date.now() });
    $('editDialog').close();
    changed();
  });

  for (const [minutes, label] of LEAD_OPTIONS) $('leadSelect').append(el('option', { value: minutes, textContent: label }));
  $('leadSelect').value = settings.lead;
  $('leadSelect').addEventListener('change', () => { settings.lead = Number($('leadSelect').value); saveSettings(); });
  $('settingsBtn').addEventListener('click', () => { renderNotify(); renderSync(); $('settingsDialog').showModal(); });
  $('settingsClose').addEventListener('click', () => $('settingsDialog').close());
  $('notifyBtn').addEventListener('click', async () => { await Notification.requestPermission(); renderNotify(); });
  $('syncOpen').addEventListener('click', () => connect(() => window.showOpenFilePicker({ types: fileTypes })));
  $('syncNew').addEventListener('click', () => connect(() => window.showSaveFilePicker({ suggestedName: 'malmemo-sync.json', types: fileTypes })));
  $('syncNow').addEventListener('click', () => syncNow(true));
  $('syncOff').addEventListener('click', async () => {
    syncHandle = null;
    syncState = { status: 'off', message: '' };
    await idbDo('readwrite', (s) => s.delete('sync')).catch(() => {});
    renderSync();
  });
  $('syncState').addEventListener('click', () => { if (syncState.status === 'permission') syncNow(true); });
  $('exportBtn').addEventListener('click', () => {
    const a = el('a', { href: URL.createObjectURL(new Blob([serialize(memos)], { type: 'application/json' })), download: 'malmemo-sync.json' });
    a.click();
    URL.revokeObjectURL(a.href);
  });
  $('importBtn').addEventListener('click', () => $('importFile').click());
  $('importFile').addEventListener('change', async () => {
    const file = $('importFile').files[0];
    $('importFile').value = '';
    if (!file) return;
    try {
      const before = live().length;
      importText(await file.text());
      alert(`가져오기를 마쳤습니다. 기록 ${before}건 → ${live().length}건`);
    } catch (e) {
      alert('가져오지 못했습니다: ' + (e.message || e));
    }
  });

  // ---- 시작 ---------------------------------------------------------------
  memos = memos.filter((m) => m && m.uid).map(normalizeMemo);
  render();
  renderStatus();
  renderSync();
  setInterval(tick, 10000);
  setInterval(render, 60000); // "오늘/내일", 지난 일정 표시를 최신으로
  setInterval(() => syncNow(), 20000);
  window.addEventListener('focus', () => syncNow());
  if (canPickFiles) {
    idbDo('readonly', (s) => s.get('sync')).then((handle) => {
      if (handle) { syncHandle = handle; syncNow(); }
    }).catch(() => {});
  }

  // 자동 테스트용 창구
  window.__malmemo = {
    tick, importText, serialize: () => serialize(memos),
    syncWith: async (handle) => { syncHandle = handle; await syncNow(); return syncState; },
  };
})();

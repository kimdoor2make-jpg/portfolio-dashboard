// 컴퓨터 앱을 실제 브라우저(Chromium)에서 열어 확인한다.   실행: node desktop/build.js && node desktop/test-ui.js
const { chromium } = require('playwright');
const assert = require('assert');
const path = require('path');

(async () => {
  const browser = await chromium.launch();
  const page = await browser.newPage({ viewport: { width: 900, height: 760 }, deviceScaleFactor: 2 });
  const errors = [];
  page.on('pageerror', (e) => errors.push(e.message));
  page.on('console', (m) => { if (m.type() === 'error') errors.push(m.text()); });
  page.on('dialog', (d) => d.accept());
  await page.clock.install({ time: new Date(2026, 11, 18, 10, 0, 0) }); // 금요일 오전 10시
  await page.goto('file://' + path.join(__dirname, 'malmemo.html'));

  const add = async (text) => { await page.fill('#input', text); await page.press('#input', 'Enter'); };

  // 입력하는 동안 분류·일정 미리보기
  await page.fill('#input', '내일 오후 3시에 치과 예약');
  assert.match(await page.textContent('#status'), /자동 분류: 건강.*12월 19일.*오후 3:00/);
  await page.press('#input', 'Enter');
  await add('우유랑 계란 사야 함');
  await add('매주 월요일 10시 주간 회의');
  await add('30분 뒤에 빨래 꺼내기');
  assert.strictEqual(await page.locator('.card').count(), 4);
  assert.match(await page.textContent('#list'), /오늘 · 12월 18일 금요일/);
  assert.match(await page.textContent('#list'), /🔁 매주 · 12월 21일 \(월\) 오전 10:00/);

  // 분류로 걸러 보기
  await page.click('.chip:text("쇼핑")');
  assert.strictEqual(await page.locator('.card').count(), 1);
  await page.click('.chip:text("전체")');

  // 일정 탭: 가까운 일정부터, 일정이 없는 기록은 빠진다
  await page.click('.tab[data-tab="schedule"]');
  const cards = await page.locator('.card .text').allTextContents();
  assert.deepStrictEqual(cards, ['30분 뒤에 빨래 꺼내기', '내일 오후 3시에 치과 예약', '매주 월요일 10시 주간 회의']);

  // 알람: 30분 뒤 일정이 시각이 되면 화면에 뜬다
  await page.clock.fastForward('31:00');
  assert.match(await page.textContent('#alerts'), /30분 뒤에 빨래 꺼내기/);
  assert.strictEqual(await page.locator('.alert').count(), 1);
  await page.click('.alert button');

  // 반복 일정은 회차가 지나면 다음 주로 넘어가고 알람도 다시 울린다
  await page.clock.fastForward(3 * 24 * 3600 * 1000 + 60000); // 월요일 10:32
  assert.match(await page.textContent('#alerts'), /주간 회의/);
  await page.click('.tab[data-tab="schedule"]');
  assert.match(await page.textContent('#list'), /🔁 매주 · 12월 28일 \(월\) 오전 10:00/);

  // 수정: 일정을 없애면 일정 탭에서 사라진다
  await page.click('.card:has-text("주간 회의")');
  await page.click('#editNoEvent');
  await page.click('#editSave');
  assert.strictEqual(await page.locator('.card:has-text("주간 회의")').count(), 0);

  // 삭제
  await page.click('.tab[data-tab="timeline"]');
  await page.click('.card:has-text("우유랑")');
  await page.click('#editDelete');
  assert.strictEqual(await page.locator('.card').count(), 3);

  // 휴대폰에서 온 연동 내용 합치기: 새 기록은 들어오고, 더 나중에 고친 내용이 이기고, 지운 것은 지워진다
  const mine = JSON.parse(await page.evaluate(() => window.__malmemo.serialize())).memos;
  const dentist = mine.find((m) => m.text.includes('치과'));
  const laundry = mine.find((m) => m.text.includes('빨래'));
  const fromPhone = JSON.stringify({
    app: 'malmemo', version: 1, memos: [
      { ...dentist, text: '내일 오후 4시에 치과 예약 (폰에서 고침)', updatedAt: dentist.updatedAt + 9e9 },
      { ...laundry, deleted: true, text: '', eventAt: null, updatedAt: laundry.updatedAt + 9e9 },
      { uid: 'phone-1', text: '폰에서 쓴 메모', createdAt: dentist.createdAt, updatedAt: 1, category: 'NOTE', eventAt: null, allDay: false, alarmOn: true, repeat: 'NONE', deleted: false },
    ],
  });
  await page.evaluate((t) => window.__malmemo.importText(t), fromPhone);
  const texts = await page.locator('.card .text').allTextContents();
  assert.deepStrictEqual(texts.sort(), ['내일 오후 4시에 치과 예약 (폰에서 고침)', '매주 월요일 10시 주간 회의', '폰에서 쓴 메모'].sort());
  // 지운 기록은 "지움" 표시로 남아 다시 내보낼 때 상대 기기에도 전달된다
  const out = JSON.parse(await page.evaluate(() => window.__malmemo.serialize())).memos;
  assert.strictEqual(out.filter((m) => m.deleted).length, 2);

  // 휴대폰 앱과 같은 파일 형식을 읽는다 (휴대폰 쪽 FileSyncTest 도 같은 견본 파일을 읽는다)
  const sample = require('fs').readFileSync(path.join(__dirname, '../fixtures/sync-sample.json'), 'utf8');
  await page.evaluate((t) => window.__malmemo.importText(t), sample);
  assert.strictEqual(await page.locator('.card:has-text("우유랑 계란 사야 함")').count(), 1);
  const after = JSON.parse(await page.evaluate(() => window.__malmemo.serialize())).memos;
  assert.deepStrictEqual(after.find((m) => m.uid === 'sample-1'), JSON.parse(sample).memos[0]);
  assert.strictEqual(after.find((m) => m.uid === 'sample-3').deleted, true);
  await page.click('.card:has-text("우유랑 계란 사야 함")');
  await page.click('#editDelete');

  // 새로 고쳐도 기록이 남아 있다
  await page.reload();
  assert.strictEqual(await page.locator('.card').count(), 4); // 남은 3건 + 견본 파일의 주간 회의

  // 자동 연동: 가짜 연동 파일로 읽기·합치기·쓰기를 확인한다 (파일 고르기 창은 자동으로 누를 수 없어 가짜를 쓴다)
  const synced = await page.evaluate(async (sample) => {
    const file = { content: sample, writes: 0 };
    const handle = {
      name: 'malmemo-sync.json',
      queryPermission: async () => 'granted',
      getFile: async () => ({ text: async () => file.content }),
      createWritable: async () => ({ write: async (t) => { file.content = t; file.writes++; }, close: async () => {} }),
    };
    const m = window.__malmemo;
    const first = await m.syncWith(handle);          // 파일의 내용을 받고, 내 기록을 파일에 쓴다
    const afterFirst = file.writes;
    const second = await m.syncWith(handle);         // 바뀐 게 없으면 다시 쓰지 않는다
    const rewrites = file.writes - afterFirst;
    const mineInFile = JSON.parse(file.content).memos.some((x) => x.uid === 'phone-1');
    file.content = '{ 반쯤 올라온 파일';             // 알아볼 수 없는 파일은 덮어쓰지 않는다
    const broken = await m.syncWith(handle);
    return { first, second, rewrites, mineInFile, broken, untouched: file.content === '{ 반쯤 올라온 파일' };
  }, sample);
  assert.deepStrictEqual(
    { ...synced, broken: synced.broken.status },
    { first: synced.first, second: synced.second, rewrites: 0, mineInFile: true, broken: 'error', untouched: true });
  assert.strictEqual(synced.first.status, 'ok');
  assert.strictEqual(synced.second.status, 'ok');
  assert.strictEqual(await page.locator('.card:has-text("우유랑 계란 사야 함")').count(), 0); // 지운 기록이 되살아나지 않는다

  // 연동 파일 기능을 쓸 수 있는 환경인지 (file:// 로 연 Chromium)
  const caps = await page.evaluate(() => ({ secure: isSecureContext, picker: 'showOpenFilePicker' in window, notify: 'Notification' in window }));
  console.log('브라우저 기능:', JSON.stringify(caps));

  assert.deepStrictEqual(errors, []);
  await browser.close();
  console.log('통과: 화면 테스트');
})().catch((e) => { console.error(e); process.exit(1); });

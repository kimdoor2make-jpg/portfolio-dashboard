// 컴퓨터 앱의 분석 엔진이 휴대폰 앱(Kotlin)과 같은 결과를 내는지 확인한다.
// 기준표 fixtures/expected.tsv 는 Kotlin 쪽 FixtureTest 가 만든다.   실행: node desktop/test.js
const fs = require('fs');
const path = require('path');
const assert = require('assert');
const Engine = require('./src/engine.js');

const pad = (n) => String(n).padStart(2, '0');
const iso = (w) => {
  const base = `${w.getUTCFullYear()}-${pad(w.getUTCMonth() + 1)}-${pad(w.getUTCDate())}T${pad(w.getUTCHours())}:${pad(w.getUTCMinutes())}`;
  return w.getUTCSeconds() ? `${base}:${pad(w.getUTCSeconds())}` : base;
};
const parseIso = (s) => {
  const [y, mo, d, h, mi] = s.split(/[-T:]/).map(Number);
  return Engine.wall(y, mo, d, h, mi);
};

const lines = fs.readFileSync(path.join(__dirname, '../fixtures/expected.tsv'), 'utf8').split('\n').filter(Boolean);
let failed = 0;
for (const line of lines) {
  const [now, sentence, category, dateTime, allDay, repeat] = line.split('\t');
  const schedule = Engine.parse(sentence, parseIso(now));
  const actual = [
    now, sentence, Engine.classify(sentence, schedule !== null),
    schedule ? iso(schedule.dateTime) : '-', String(schedule ? schedule.allDay : false), schedule ? schedule.repeat : 'NONE',
  ].join('\t');
  if (actual !== line) {
    failed++;
    console.log(`다름:\n  기준 ${line}\n  결과 ${actual}`);
  }
}

// 반복 회차 (Kotlin 의 nextOccurrence 테스트와 같은 값)
const w = Engine.wall;
const anchor = w(2026, 12, 21, 10, 0);
const next = (repeat, after) => Engine.nextOccurrence(anchor, repeat, after);
assert.deepStrictEqual(next('WEEKLY', w(2026, 12, 18, 10, 0)), anchor);
assert.deepStrictEqual(next('WEEKLY', anchor), w(2026, 12, 28, 10, 0));
assert.deepStrictEqual(next('WEEKLY', w(2027, 2, 22, 10, 0)), w(2027, 3, 1, 10, 0));
assert.deepStrictEqual(next('WEEKDAYS', w(2026, 12, 25, 10, 0)), w(2026, 12, 28, 10, 0));
assert.deepStrictEqual(next('MONTHLY', anchor), w(2027, 1, 21, 10, 0));
assert.deepStrictEqual(next('YEARLY', anchor), w(2027, 12, 21, 10, 0));
assert.deepStrictEqual(next('DAILY', anchor), w(2026, 12, 22, 10, 0));
assert.strictEqual(next('NONE', anchor), null);
const end = w(2027, 1, 31, 9, 0);
assert.deepStrictEqual(Engine.nextOccurrence(end, 'MONTHLY', end), w(2027, 2, 28, 9, 0));
assert.deepStrictEqual(Engine.nextOccurrence(end, 'MONTHLY', w(2027, 2, 28, 9, 0)), w(2027, 3, 31, 9, 0));

// 합치기: 나중에 고친 쪽이 이기고, 지운 표시도 전달된다.
const a = { uid: 'a', text: '폰에서 고침', updatedAt: 20 };
const merged = Engine.merge(
  [{ uid: 'a', text: '옛 내용', updatedAt: 10 }, { uid: 'b', text: '컴퓨터에만', updatedAt: 5 }, { uid: 'd', text: '지울 것', updatedAt: 1 }],
  [a, { uid: 'c', text: '폰에만', updatedAt: 7 }, { uid: 'd', text: '', updatedAt: 9, deleted: true }],
);
assert.strictEqual(merged.changed, true);
assert.deepStrictEqual(merged.memos.map((m) => m.uid).sort(), ['a', 'b', 'c', 'd']);
assert.strictEqual(merged.memos.find((m) => m.uid === 'a').text, '폰에서 고침');
assert.strictEqual(merged.memos.find((m) => m.uid === 'd').deleted, true);
assert.strictEqual(Engine.merge(merged.memos, [a]).changed, false);

// 반복 알람: 10분 전에 울리고, 울린 회차 다음에는 다음 주 회차로 넘어간다.
const t0 = new Date(2026, 11, 18, 10, 0).getTime();
const memo = { eventAt: new Date(2026, 11, 21, 10, 0).getTime(), allDay: false, alarmOn: true, repeat: 'WEEKLY' };
const first = Engine.nextAlarm(memo, 10, t0);
assert.strictEqual(first.triggerAt, memo.eventAt - 600000);
const second = Engine.nextAlarm(memo, 10, first.triggerAt, first.occurrence);
assert.strictEqual(second.occurrence, new Date(2026, 11, 28, 10, 0).getTime());
assert.strictEqual(Engine.nextAlarm({ ...memo, repeat: 'NONE' }, 10, first.triggerAt, first.occurrence), null);

console.log(failed ? `실패 ${failed}건 / ${lines.length}건` : `통과: 기준표 ${lines.length}건 모두 일치 + 회차·합치기·알람 확인`);
process.exit(failed ? 1 : 0);

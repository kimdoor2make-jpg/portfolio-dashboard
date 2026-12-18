// 말메모 분석 엔진 (컴퓨터용).
// 휴대폰 앱의 core/ (Kotlin: Classifier, ScheduleParser, Recurrence) 를 그대로 옮긴 것이다.
// 두 쪽이 같은 결과를 내는지는 fixtures/expected.tsv 로 대조한다 (desktop/test.js).
// 규칙을 바꿀 때는 반드시 양쪽을 함께 고칠 것.
const Engine = (() => {
  'use strict';

  // ---- 날짜 도우미 -------------------------------------------------------
  // "벽시계 시각"(시간대 없는 날짜·시각)을 UTC 기준 Date 로 표현한다. 서머타임의 영향을 받지 않는다.
  const DAY = 86400000;
  const wall = (y, mo, d, h = 0, mi = 0, s = 0, ms = 0) => new Date(Date.UTC(y, mo - 1, d, h, mi, s, ms));
  const year = (w) => w.getUTCFullYear();
  const month = (w) => w.getUTCMonth() + 1;
  const dayOf = (w) => w.getUTCDate();
  const hourOf = (w) => w.getUTCHours();
  const dateOf = (w) => wall(year(w), month(w), dayOf(w));
  const dow = (w) => ((w.getUTCDay() + 6) % 7) + 1; // 월=1 … 일=7
  const addMs = (w, n) => new Date(w.getTime() + n);
  const addDays = (w, n) => addMs(w, n * DAY);
  const addMinutes = (w, n) => addMs(w, n * 60000);
  const addHours = (w, n) => addMs(w, n * 3600000);
  const daysInMonth = (y, mo) => new Date(Date.UTC(y, mo, 0)).getUTCDate();
  /** 달을 더한다. 그 달에 없는 날은 말일로 당긴다 (1월 31일 + 1달 = 2월 28일). */
  const addMonths = (w, n) => {
    const total = year(w) * 12 + (month(w) - 1) + n;
    const y = Math.floor(total / 12);
    const mo = (total % 12 + 12) % 12 + 1;
    const d = Math.min(dayOf(w), daysInMonth(y, mo));
    return wall(y, mo, d, hourOf(w), w.getUTCMinutes(), w.getUTCSeconds(), w.getUTCMilliseconds());
  };
  const safeDate = (y, mo, d) => (mo >= 1 && mo <= 12 && d >= 1 && d <= daysInMonth(y, mo) ? wall(y, mo, d) : null);
  const atTime = (date, t) => wall(year(date), month(date), dayOf(date), t.hour, t.minute);
  const after = (a, b) => a.getTime() > b.getTime();
  const before = (a, b) => a.getTime() < b.getTime();
  /** 실제 시각(epoch ms) ↔ 이 컴퓨터 시간대의 벽시계 시각 */
  const toWall = (ms) => {
    const d = new Date(ms);
    return wall(d.getFullYear(), d.getMonth() + 1, d.getDate(), d.getHours(), d.getMinutes(), d.getSeconds(), d.getMilliseconds());
  };
  const fromWall = (w) =>
    new Date(year(w), month(w) - 1, dayOf(w), hourOf(w), w.getUTCMinutes(), w.getUTCSeconds(), w.getUTCMilliseconds()).getTime();

  // ---- 분류 ---------------------------------------------------------------
  const CATEGORIES = {
    WORK: '업무', APPOINTMENT: '약속·일정', TODO: '할 일', SHOPPING: '쇼핑', MONEY: '금전',
    HEALTH: '건강', STUDY: '공부', IDEA: '아이디어', NOTE: '메모',
  };
  const REPEATS = { NONE: '반복 없음', DAILY: '매일', WEEKDAYS: '평일', WEEKLY: '매주', MONTHLY: '매달', YEARLY: '매년' };

  const rules = [
    ['HEALTH', ['병원', '치과', '약국', '약 먹', '약먹', '복용', '진료', '검진', '운동', '헬스', '요가',
      '필라테스', '산책', '러닝', '달리기', '수영', '다이어트', '혈압', '혈당', '주사', '접종',
      '한의원', '안과', '내과', '피부과', '정형외과', '이비인후과', '물리치료', '영양제', '처방']],
    ['MONEY', ['은행', '입금', '송금', '이체', '계좌', '월급', '카드값', '카드 대금', '결제', '납부', '세금',
      '공과금', '관리비', '월세', '전세', '대출', '이자', '보험료', '적금', '환불', '지출',
      '수입', '가계부', '빌려', '갚', '연말정산', '청구서', '요금']],
    ['SHOPPING', ['사야', '사기', '살 것', '살것', '사 오', '사오', '사올', '사와', '사다', '구매', '구입',
      '주문', '장보기', '장 보', '마트', '쇼핑', '택배', '배송', '편의점', '시장', '우유',
      '계란', '휴지', '세제', '반찬']],
    ['WORK', ['회의', '미팅', '보고서', '업무', '출장', '거래처', '프로젝트', '마감', '제출', '발표',
      '팀장', '부장', '과장', '회사', '출근', '퇴근', '야근', '결재', '견적', '계약', '납품',
      '메일', '기획', '면접', '고객', '워크숍', '워크샵', '세미나']],
    ['STUDY', ['공부', '시험', '숙제', '과제', '수업', '강의', '학원', '복습', '예습', '독서', '책 읽',
      '단어', '영어', '자격증', '학교', '레포트', '리포트', '논문', '수강']],
    ['APPOINTMENT', ['약속', '만나', '만남', '모임', '식사', '밥 먹', '생일', '결혼식', '돌잔치', '파티',
      '동창회', '회식', '데이트', '여행', '예약', '영화', '공연', '송년회', '신년회', '집들이',
      '장례식', '제사', '기념일']],
    ['IDEA', ['아이디어', '생각', '떠올', '영감', '어떨까', '하면 좋겠', '만들어 보', '만들어보', '구상']],
    ['TODO', ['해야', '하기', '할 것', '할것', '할 일', '할일', '챙기', '잊지 말', '잊지말', '까먹지',
      '보내기', '신청', '예매', '청소', '빨래', '정리', '수리', '맡기', '찾으러', '반납',
      '연락', '전화', '갱신', '등록']],
  ];
  // "35만원", "12,000원", 말로 입력한 "삼만원"
  const moneyAmount = /\d[\d,]*\s*(만\s*원|천\s*원|원)|[일이삼사오육칠팔구십백천만]{2,}\s*원/;
  const endsWithNounForm = /[가-힣]기[\s.!]*$/;

  function classify(text, hasSchedule = false) {
    let best = 'NOTE';
    let bestScore = 0;
    for (const [category, keywords] of rules) {
      let score = keywords.filter((k) => text.includes(k)).length * 2;
      if (category === 'MONEY' && moneyAmount.test(text)) score += 3;
      if (category === 'IDEA' && text.includes('아이디어')) score += 2;
      if (category === 'TODO' && endsWithNounForm.test(text)) score += 1;
      if (score > bestScore) { bestScore = score; best = category; }
    }
    if (bestScore === 0 && hasSchedule) return 'APPOINTMENT';
    return best;
  }

  // ---- 반복 회차 ----------------------------------------------------------
  /** anchor 에서 시작해 repeat 주기로 되풀이되는 회차 가운데 aft 보다 뒤인 첫 회차. (벽시계 시각) */
  function nextOccurrence(anchor, repeat, aft) {
    if (repeat === 'NONE') return after(anchor, aft) ? anchor : null;
    let step;
    let estimate;
    if (repeat === 'DAILY' || repeat === 'WEEKDAYS') {
      step = (k) => addDays(anchor, k);
      estimate = Math.floor((aft - anchor) / DAY);
    } else if (repeat === 'WEEKLY') {
      step = (k) => addDays(anchor, 7 * k);
      estimate = Math.floor((aft - anchor) / (7 * DAY));
    } else if (repeat === 'MONTHLY') {
      step = (k) => addMonths(anchor, k);
      estimate = (year(aft) - year(anchor)) * 12 + (month(aft) - month(anchor));
    } else {
      step = (k) => addMonths(anchor, 12 * k);
      estimate = year(aft) - year(anchor);
    }
    let k = Math.max(0, estimate - 1);
    for (;;) {
      const candidate = step(k);
      const weekdayOk = repeat !== 'WEEKDAYS' || dow(candidate) < 6;
      if (after(candidate, aft) && weekdayOk) return candidate;
      k++;
    }
  }

  // ---- 일정 해석 ----------------------------------------------------------
  const korNum = { 한: 1, 두: 2, 세: 3, 네: 4, 다섯: 5, 여섯: 6, 일곱: 7, 여덟: 8, 아홉: 9, 열: 10, 열한: 11, 열두: 12 };
  const korDays = { 하루: 1, 이틀: 2, 사흘: 3, 나흘: 4, 일주일: 7, 보름: 15 };
  const WEEKDAYS = '월화수목금토일';
  const AFTER = '(?:뒤|후|있다가|이따가)(?!풀이)';
  const MER = '(오전|오후|아침|점심|낮|저녁|밤|새벽)';

  const relHourRe = new RegExp(`((?<!\\d)\\d{1,3}|한|두|세|네|다섯)\\s*시간\\s*(?:(\\d+)\\s*분|(반))?\\s*${AFTER}`);
  const relMinRe = new RegExp(`(?<!\\d)(\\d{1,4})\\s*분\\s*${AFTER}`);
  const fullDateRe = /(?<!\d)(\d{4})\s*[-./년]\s*(\d{1,2})\s*[-./월]\s*(\d{1,2})(?!\d)/;
  const monthDayRe = /(?<!\d)(\d{1,2})\s*월\s*(\d{1,2})\s*일/;
  const slashDateRe = /(?<![\d/])(\d{1,2})\/(\d{1,2})(?![\d/])/;
  const nextMonthDayRe = /다음\s*달\s*(\d{1,2})\s*일/;
  const relDayRe = new RegExp(`(?<!\\d)(\\d{1,3})\\s*(일|주일|주|달|개월)\\s*${AFTER}`);
  const relDayWordRe = new RegExp(`(하루|이틀|사흘|나흘|일주일|보름)\\s*${AFTER}`);
  const relMonthWordRe = new RegExp(`(?<![가-힣])(한|두|세|네)\\s*달\\s*${AFTER}`);
  const weekRe = new RegExp(`(이번|다음|다다음)\\s*주(?:\\s*([${WEEKDAYS}])요일|\\s*(말)|(?=\\s|에|는|은|중|내|까지|부터|$))`);
  const weekendRe = /주말/;
  const dayWordRe = /그저께|어제|오늘|내일|모레|글피/;
  const bareWeekdayRe = new RegExp(`([${WEEKDAYS}])요일`);
  const bareDayRe = /(?<![\d./-])(?<!월\s{0,2})(\d{1,2})일(?=$|[\s,.(]|에|날|까지|부터|은)(?!\s*(?:동안|간|전|뒤|후|째|정도|만에|이상|밖에|연속))/;
  const timeRe = new RegExp(
    `(?:${MER}\\s*)?((?<!\\d)\\d{1,2}|(?<![가-힣])(?:열한|열두|한|두|세|네|다섯|여섯|일곱|여덟|아홉|열))\\s*시(?!간)\\s*(?:(\\d{1,2})\\s*분|(반))?`, 'g');
  const colonTimeRe = new RegExp(`(?:${MER}\\s*)?(?<![\\d:])(\\d{1,2}):(\\d{2})(?![\\d:])`, 'g');
  const periodRe = /(오전|오후|아침|점심|저녁|밤)(?=에|때|\s|$)/;
  const weekdaysRepeatRe = /(?:평일|주중)\s*(?:마다|매일|에는)|매일\s*평일/;
  const yearlyRe = /매년|해마다|매해/;
  const monthlyRe = /매달|매월|달마다/;
  const monthlyDayRe = /(?:매달|매월|달마다)\s*(\d{1,2})\s*일/;
  const weeklyRe = new RegExp(`매주|주마다|[${WEEKDAYS}]요일\\s*마다`);
  const dailyRe = /매일|날마다|맨날/;

  const num = (s) => (/^\d+$/.test(s) ? parseInt(s, 10) : korNum[s]);

  const normalize = (raw) => spokenNumbers(raw
    .replace(/(?:내일|낼)\s*모레/g, '모레')
    .replace(/(?<![가-힣])낼(?=\s|$)/g, '내일')
    .replaceAll('담주', '다음 주')
    .replaceAll('담달', '다음 달')
    .replace(new RegExp(`([${WEEKDAYS}])욜`, 'g'), '$1요일'));

  // ---- 말로 입력한 문장: 한글로 받아 적힌 숫자를 아라비아 숫자로 ----
  // 날짜·시간 단위 바로 앞에 붙은 것만 바꾼다. ("오일 교환", "이분" 같은 낱말은 건드리지 않는다)
  const SINO = '[일이삼사오육칠팔구십]';
  const NATIVE_HOUR = '(?:열한|열두|한|두|세|네|다섯|여섯|일곱|여덟|아홉|열)';
  const sinoDigit = { 일: 1, 이: 2, 삼: 3, 사: 4, 오: 5, 육: 6, 칠: 7, 팔: 8, 구: 9 };
  const sinoShape = /^(?:([이삼사오육칠팔구])?(십))?([일이삼사오육칠팔구])?$/;
  const gluedMeridiemRe = new RegExp(`${MER}(?=${NATIVE_HOUR}\\s*시(?!간))`, 'g');
  const spokenMonthDayRe = new RegExp(`(?<![가-힣\\d])(시|유|${SINO}{1,2}|\\d{1,2})\\s*월\\s*(${SINO}{1,3}|\\d{1,2})\\s*일`, 'g');
  const spokenMinuteAfterHourRe = new RegExp(`시\\s*(${SINO}{1,3})\\s*분`, 'g');
  const spokenRelMinuteRe = new RegExp(`(?<![가-힣])(${SINO}{1,3})\\s*분(?=\\s*(?:뒤|후|있다가|이따가))`, 'g');
  const spokenRelDayRe = new RegExp(`(?<![가-힣])(${SINO}{1,3})\\s*(일|주일|주|개월)(?=\\s*(?:뒤|후))`, 'g');
  const spokenDayRe = new RegExp(`(?<![가-힣])(${SINO}{2,3})\\s*일(?=$|[\\s,.(]|에|날|까지|부터|은)`, 'g');

  /** "이십오" → 25, "시"(시월) → 10, "유"(유월) → 6, "12" → 12. 숫자가 아니면 null. */
  function sino(s) {
    if (/^\d+$/.test(s)) return parseInt(s, 10);
    if (s === '시') return 10;
    if (s === '유') return 6;
    const m = s ? sinoShape.exec(s) : null;
    if (!m) return null;
    const tens = m[2] ? (m[1] ? sinoDigit[m[1]] : 1) * 10 : 0;
    return tens + (m[3] ? sinoDigit[m[3]] : 0);
  }

  const spokenNumbers = (text) => text
    .replace(gluedMeridiemRe, (v) => v + ' ') // "오후세시" → "오후 세시"
    .replace(spokenMonthDayRe, (v, a, b) => {
      const mo = sino(a);
      const d = sino(b);
      return mo === null || d === null || mo < 1 || mo > 12 || d < 1 || d > 31 ? v : `${mo}월 ${d}일`;
    })
    .replace(spokenMinuteAfterHourRe, (v, a) => (sino(a) === null ? v : `시 ${sino(a)}분`))
    .replace(spokenRelMinuteRe, (v, a) => (sino(a) === null ? v : `${sino(a)}분`))
    .replace(spokenRelDayRe, (v, a, unit) => (sino(a) === null ? v : `${sino(a)}${unit}`))
    .replace(spokenDayRe, (v, a) => { const d = sino(a); return d !== null && d >= 1 && d <= 31 ? `${d}일` : v; });

  /** 문장에서 일정을 찾는다. now 와 결과의 dateTime 은 벽시계 시각. 없으면 null. */
  function parse(raw, now) {
    const text = normalize(raw);
    const base = wall(year(now), month(now), dayOf(now), hourOf(now), now.getUTCMinutes());
    const today = dateOf(base);

    const repeat = findRepeat(text);
    if (repeat !== 'NONE') return parseRepeating(text, base, repeat);

    const rel = relative(text, base);
    if (rel) return { dateTime: rel, allDay: false, repeat: 'NONE' };

    const dateHit = findDate(text, today);
    let timeHit = findTime(text);
    if (!timeHit && dateHit) timeHit = findPeriod(text);

    if (dateHit) {
      if (before(dateHit.date, today)) return null;
      if (!timeHit) {
        if (dateHit.isTodayWord) return null;
        return { dateTime: dateHit.date, allDay: true, repeat: 'NONE' };
      }
      let dt = addDays(atTime(dateHit.date, timeHit), timeHit.dayAdd);
      if (!after(dt, base) && dateHit.date.getTime() === today.getTime()) {
        if (dateHit.bareWeekday) dt = addDays(dt, 7);
        else if (timeHit.ambiguous && timeHit.hour < 12 && after(addHours(dt, 12), base)) dt = addHours(dt, 12);
      }
      return after(dt, base) ? { dateTime: dt, allDay: false, repeat: 'NONE' } : null;
    }

    if (timeHit) {
      if (isPastTense(text)) return null;
      let dt = addDays(atTime(today, timeHit), timeHit.dayAdd);
      if (!after(dt, base)) {
        dt = timeHit.ambiguous && timeHit.hour < 12 && after(addHours(dt, 12), base) ? addHours(dt, 12) : addDays(dt, 1);
      }
      return { dateTime: dt, allDay: false, repeat: 'NONE' };
    }
    return null;
  }

  function findRepeat(text) {
    if (weekdaysRepeatRe.test(text)) return 'WEEKDAYS';
    if (yearlyRe.test(text)) return 'YEARLY';
    if (monthlyRe.test(text)) return 'MONTHLY';
    if (weeklyRe.test(text)) return 'WEEKLY';
    if (dailyRe.test(text)) return 'DAILY';
    return 'NONE';
  }

  function parseRepeating(text, base, repeat) {
    if (isPastTense(text)) return null;
    const today = dateOf(base);
    const timeHit = findTime(text) || findPeriod(text);
    let startDate;
    if (repeat === 'DAILY' || repeat === 'WEEKDAYS') {
      startDate = today;
    } else if (repeat === 'WEEKLY') {
      const hit = findDate(text, today);
      if (hit) startDate = hit.date;
      else if (timeHit) startDate = today;
      else return null;
    } else if (repeat === 'MONTHLY') {
      const m = monthlyDayRe.exec(text);
      if (m) {
        const day = parseInt(m[1], 10);
        const next = addMonths(today, 1);
        startDate = safeDate(year(today), month(today), day) || safeDate(year(next), month(next), day);
        if (!startDate) return null;
      } else {
        const hit = findDate(text, today);
        if (!hit) return null;
        startDate = hit.date;
      }
    } else {
      const hit = findDate(text, today);
      if (!hit) return null;
      startDate = hit.date;
    }
    const allDay = !timeHit;
    const anchor = timeHit ? addDays(atTime(startDate, timeHit), timeHit.dayAdd) : startDate;
    const aft = allDay ? addMs(today, -1000) : base;
    const first = nextOccurrence(anchor, repeat, aft);
    return first ? { dateTime: first, allDay, repeat } : null;
  }

  function relative(text, base) {
    let m = relHourRe.exec(text);
    if (m) {
      const hours = num(m[1]);
      if (hours !== undefined) {
        const minutes = m[2] ? parseInt(m[2], 10) : m[3] ? 30 : 0;
        return addMinutes(addHours(base, hours), minutes);
      }
    }
    m = relMinRe.exec(text);
    if (m) return addMinutes(base, parseInt(m[1], 10));
    return null;
  }

  function findDate(text, today) {
    let m = fullDateRe.exec(text);
    if (m) {
      const d = safeDate(+m[1], +m[2], +m[3]);
      if (d) return { date: d };
    }
    m = monthDayRe.exec(text) || slashDateRe.exec(text);
    if (m) {
      let d = null;
      for (let i = 0; i <= 4 && !d; i++) d = safeDate(year(today) + i, +m[1], +m[2]);
      if (!d) return null;
      return { date: before(d, addDays(today, -60)) ? addMonths(d, 12) : d };
    }
    m = nextMonthDayRe.exec(text);
    if (m) {
      const next = addMonths(today, 1);
      const d = safeDate(year(next), month(next), +m[1]);
      if (d) return { date: d };
    }
    m = relDayRe.exec(text);
    if (m) {
      const n = +m[1];
      if (m[2] === '일') return { date: addDays(today, n) };
      if (m[2] === '주' || m[2] === '주일') return { date: addDays(today, 7 * n) };
      return { date: addMonths(today, n) };
    }
    m = relDayWordRe.exec(text);
    if (m) return { date: addDays(today, korDays[m[1]]) };
    m = relMonthWordRe.exec(text);
    if (m) return { date: addMonths(today, korNum[m[1]]) };
    m = weekRe.exec(text);
    if (m) {
      const weeks = m[1] === '이번' ? 0 : m[1] === '다음' ? 1 : 2;
      const monday = addDays(today, -(dow(today) - 1) + 7 * weeks);
      if (m[2]) return { date: addDays(monday, WEEKDAYS.indexOf(m[2])) };
      if (m[3]) return { date: addDays(monday, 5) };
      if (weeks > 0) return { date: monday };
    }
    m = dayWordRe.exec(text);
    if (m) {
      switch (m[0]) {
        case '그저께': return { date: addDays(today, -2) };
        case '어제': return { date: addDays(today, -1) };
        case '오늘': return { date: today, isTodayWord: true };
        case '내일': return { date: addDays(today, 1) };
        case '모레': return { date: addDays(today, 2) };
        default: return { date: addDays(today, 3) };
      }
    }
    if (weekendRe.test(text)) {
      return { date: dow(today) === 7 ? today : addDays(today, 6 - dow(today)) };
    }
    m = bareWeekdayRe.exec(text);
    if (m) {
      const target = WEEKDAYS.indexOf(m[1]) + 1;
      return { date: addDays(today, (target - dow(today) + 7) % 7), bareWeekday: true };
    }
    m = bareDayRe.exec(text);
    if (m) {
      const day = +m[1];
      const thisMonth = safeDate(year(today), month(today), day);
      if (thisMonth && !before(thisMonth, today)) return { date: thisMonth };
      const next = addMonths(today, 1);
      const d = safeDate(year(next), month(next), day);
      if (d) return { date: d };
    }
    return null;
  }

  function findTime(text) {
    for (const m of text.matchAll(timeRe)) {
      const hour = num(m[2]);
      if (hour === undefined) continue;
      const minute = m[3] ? parseInt(m[3], 10) : m[4] ? 30 : 0;
      const hit = resolve(m[1] || '', hour, minute);
      if (hit) return hit;
    }
    for (const m of text.matchAll(colonTimeRe)) {
      const hit = resolve(m[1] || '', parseInt(m[2], 10), parseInt(m[3], 10));
      if (hit) return hit;
    }
    if (text.includes('정오')) return { hour: 12, minute: 0, ambiguous: false, dayAdd: 0 };
    if (text.includes('자정')) return { hour: 0, minute: 0, ambiguous: false, dayAdd: 1 };
    return null;
  }

  function findPeriod(text) {
    const m = periodRe.exec(text);
    if (!m) return null;
    const hour = { 오전: 9, 오후: 14, 아침: 8, 점심: 12, 저녁: 19 }[m[1]] ?? 21;
    return { hour, minute: 0, ambiguous: false, dayAdd: 0 };
  }

  function resolve(meridiem, h, minute) {
    if (h > 24 || minute > 59) return null;
    if (h === 24) return minute === 0 ? { hour: 0, minute: 0, ambiguous: false, dayAdd: 1 } : null;
    let dayAdd = 0;
    let ambiguous = false;
    let hour;
    switch (meridiem) {
      case '':
        if (h === 0 || h >= 12) hour = h;
        else if (h <= 7) { ambiguous = true; hour = h + 12; } // "3시" 는 보통 오후 3시
        else { ambiguous = true; hour = h; }                   // "9시" 는 보통 오전 9시
        break;
      case '오전': case '아침': case '새벽':
        hour = h === 12 ? 0 : h; break;
      case '오후': case '저녁':
        hour = h < 12 ? h + 12 : h; break;
      case '낮': case '점심':
        hour = h >= 1 && h <= 6 ? h + 12 : h; break;
      default: // 밤
        if (h === 12) { dayAdd = 1; hour = 0; }
        else if (h >= 6 && h <= 11) hour = h + 12;
        else hour = h;
    }
    return { hour, minute, ambiguous, dayAdd };
  }

  function isPastTense(text) {
    const t = text.replace(/[ .!?~ㅋㅎㅠㅜ\n]+$/, '');
    const suffix = ['습니다', '어요', '는데', '다', '어', '음', '네', '지'].find((s) => t.endsWith(s));
    if (suffix === undefined) return false;
    const stem = t.slice(0, t.length - suffix.length);
    if (!stem) return false;
    const last = stem[stem.length - 1];
    if (last < '가' || last > '힣' || last === '있' || last === '겠') return false;
    return (last.charCodeAt(0) - 0xac00) % 28 === 20; // 받침 ㅆ
  }

  /** 문장 하나를 읽어 분류와 일정을 한 번에 뽑는다. eventAt 은 실제 시각(epoch ms). */
  function analyze(text, nowMs = Date.now()) {
    let schedule = null;
    try { schedule = parse(text, toWall(nowMs)); } catch (e) { schedule = null; }
    return {
      category: classify(text, schedule !== null),
      eventAt: schedule ? fromWall(schedule.dateTime) : null,
      allDay: schedule ? schedule.allDay : false,
      repeat: schedule ? schedule.repeat : 'NONE',
    };
  }

  /** afterMs 보다 뒤에 오는 이 일정의 첫 회차(epoch ms). 반복이 아니면 원래 시각 하나뿐. */
  function occurrenceAfter(memo, afterMs) {
    if (memo.eventAt == null) return null;
    const next = nextOccurrence(toWall(memo.eventAt), memo.repeat || 'NONE', toWall(afterMs));
    return next ? fromWall(next) : null;
  }

  const startOfDay = (ms) => fromWall(dateOf(toWall(ms)));

  /** 화면에 보여 줄 일정 시각: 반복 일정은 다가오는 회차, 아니면 원래 시각. */
  function displayEventAt(memo, nowMs) {
    if ((memo.repeat || 'NONE') === 'NONE') return memo.eventAt;
    return occurrenceAfter(memo, memo.allDay ? startOfDay(nowMs) - 1 : nowMs - 1);
  }

  function isUpcoming(memo, nowMs) {
    const at = displayEventAt(memo, nowMs);
    if (at == null) return false;
    return memo.allDay ? at >= startOfDay(nowMs) : at >= nowMs;
  }

  const ALL_DAY_ALARM_HOUR = 9;

  /** 다음에 울릴 알람 {triggerAt, occurrence}. 휴대폰 앱의 AlarmScheduler.next 와 같은 규칙. */
  function nextAlarm(memo, leadMinutes, nowMs, afterOccurrence = null) {
    if (memo.eventAt == null || !memo.alarmOn || memo.deleted) return null;
    let aft = afterOccurrence ?? (memo.allDay ? startOfDay(nowMs) - 1 : nowMs - 1);
    for (let i = 0; i < 3; i++) {
      const occurrence = occurrenceAfter(memo, aft);
      if (occurrence == null) return null;
      let trigger;
      if (memo.allDay) {
        const w = toWall(occurrence);
        trigger = fromWall(wall(year(w), month(w), dayOf(w), ALL_DAY_ALARM_HOUR));
      } else {
        const early = occurrence - leadMinutes * 60000;
        trigger = early > nowMs ? early : occurrence;
      }
      if (trigger > nowMs) return { triggerAt: trigger, occurrence };
      aft = occurrence;
    }
    return null;
  }

  /**
   * 두 기기의 기록을 합친다. 같은 기록(uid)은 더 나중에 고친 쪽이 이긴다.
   * 지운 기록은 deleted 표시로 남아 다른 기기에서도 지워진다.
   */
  function merge(local, remote) {
    const byUid = new Map();
    for (const m of local) byUid.set(m.uid, m);
    let changed = false;
    for (const r of remote) {
      const l = byUid.get(r.uid);
      if (!l || r.updatedAt > l.updatedAt) { byUid.set(r.uid, r); changed = true; }
    }
    return { memos: [...byUid.values()], changed };
  }

  return {
    CATEGORIES, REPEATS, classify, parse, analyze, nextOccurrence, occurrenceAfter, displayEventAt,
    isUpcoming, nextAlarm, merge, startOfDay, toWall, fromWall, wall,
  };
})();

if (typeof module !== 'undefined') module.exports = Engine;

package com.malmemo.core

/** 메모 분류. DB에는 name 으로 저장한다. */
enum class Category(val label: String) {
    WORK("업무"),
    APPOINTMENT("약속·일정"),
    TODO("할 일"),
    SHOPPING("쇼핑"),
    MONEY("금전"),
    HEALTH("건강"),
    STUDY("공부"),
    IDEA("아이디어"),
    NOTE("메모");

    companion object {
        fun fromName(name: String?): Category = entries.firstOrNull { it.name == name } ?: NOTE
    }
}

/**
 * 인터넷 없이 동작하는 키워드 기반 분류기.
 * 분류별 키워드가 문장에 몇 개 들어 있는지 점수를 매겨 가장 높은 분류를 고른다.
 * 동점이면 아래 목록에서 먼저 나온 분류가 이긴다.
 */
object Classifier {
    private val rules: List<Pair<Category, List<String>>> = listOf(
        Category.HEALTH to listOf(
            "병원", "치과", "약국", "약 먹", "약먹", "복용", "진료", "검진", "운동", "헬스", "요가",
            "필라테스", "산책", "러닝", "달리기", "수영", "다이어트", "혈압", "혈당", "주사", "접종",
            "한의원", "안과", "내과", "피부과", "정형외과", "이비인후과", "물리치료", "영양제", "처방",
        ),
        Category.MONEY to listOf(
            "은행", "입금", "송금", "이체", "계좌", "월급", "카드값", "카드 대금", "결제", "납부", "세금",
            "공과금", "관리비", "월세", "전세", "대출", "이자", "보험료", "적금", "환불", "지출",
            "수입", "가계부", "빌려", "갚", "연말정산", "청구서", "요금",
        ),
        Category.SHOPPING to listOf(
            "사야", "사기", "살 것", "살것", "사 오", "사오", "사올", "사와", "사다", "구매", "구입",
            "주문", "장보기", "장 보", "마트", "쇼핑", "택배", "배송", "편의점", "시장", "우유",
            "계란", "휴지", "세제", "반찬",
        ),
        Category.WORK to listOf(
            "회의", "미팅", "보고서", "업무", "출장", "거래처", "프로젝트", "마감", "제출", "발표",
            "팀장", "부장", "과장", "회사", "출근", "퇴근", "야근", "결재", "견적", "계약", "납품",
            "메일", "기획", "면접", "고객", "워크숍", "워크샵", "세미나",
        ),
        Category.STUDY to listOf(
            "공부", "시험", "숙제", "과제", "수업", "강의", "학원", "복습", "예습", "독서", "책 읽",
            "단어", "영어", "자격증", "학교", "레포트", "리포트", "논문", "수강",
        ),
        Category.APPOINTMENT to listOf(
            "약속", "만나", "만남", "모임", "식사", "밥 먹", "생일", "결혼식", "돌잔치", "파티",
            "동창회", "회식", "데이트", "여행", "예약", "영화", "공연", "송년회", "신년회", "집들이",
            "장례식", "제사", "기념일",
        ),
        Category.IDEA to listOf(
            "아이디어", "생각", "떠올", "영감", "어떨까", "하면 좋겠", "만들어 보", "만들어보", "구상",
        ),
        Category.TODO to listOf(
            "해야", "하기", "할 것", "할것", "할 일", "할일", "챙기", "잊지 말", "잊지말", "까먹지",
            "보내기", "신청", "예매", "청소", "빨래", "정리", "수리", "맡기", "찾으러", "반납",
            "연락", "전화", "갱신", "등록",
        ),
    )

    // "35만원", "12,000원", 말로 입력한 "삼만원"
    private val moneyAmount = Regex("""\d[\d,]*\s*(만\s*원|천\s*원|원)|[일이삼사오육칠팔구십백천만]{2,}\s*원""")
    private val endsWithNounForm = Regex("""[가-힣]기[\s.!]*$""")

    fun classify(text: String, hasSchedule: Boolean = false): Category {
        var best = Category.NOTE
        var bestScore = 0
        for ((category, keywords) in rules) {
            var score = keywords.count { text.contains(it) } * 2
            if (category == Category.MONEY && moneyAmount.containsMatchIn(text)) score += 3
            if (category == Category.IDEA && text.contains("아이디어")) score += 2
            if (category == Category.TODO && endsWithNounForm.containsMatchIn(text)) score += 1
            if (score > bestScore) {
                bestScore = score
                best = category
            }
        }
        if (bestScore == 0 && hasSchedule) return Category.APPOINTMENT
        return best
    }
}

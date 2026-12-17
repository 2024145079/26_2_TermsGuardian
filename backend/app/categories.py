"""위험·중요 조항 분류 기준.

약관의 규제에 관한 법률(약관규제법)이 불공정 약관으로 보는 유형과
개인정보 보호법의 동의 관련 쟁점을 참고해, 일반 사용자가 꼭 알아야 할
항목 위주로 정리했다. 법률 판단이 아니라 '주의해서 읽을 곳'을 알려 주는 기준이다.
"""

CATEGORIES: dict[str, dict[str, str]] = {
    "privacy_collection": {
        "label": "개인정보 수집·이용",
        "hint": "필수/선택 수집 항목, 민감정보·위치정보 수집, 보관 기간, 목적 외 이용",
    },
    "third_party_sharing": {
        "label": "제3자 제공·위탁",
        "hint": "제휴사·광고사 제공, 국외 이전, 처리 위탁, 마케팅 활용",
    },
    "auto_payment": {
        "label": "자동 결제·자동 갱신",
        "hint": "무료 체험 후 유료 전환, 정기 결제 자동 연장, 가격 변경 시 자동 적용",
    },
    "refund_cancellation": {
        "label": "환불·해지 제한",
        "hint": "환불 불가, 위약금, 해지 절차를 어렵게 하는 조건, 잔여 포인트 소멸",
    },
    "liability_limitation": {
        "label": "회사 책임 면제·제한",
        "hint": "회사의 고의·과실에도 책임을 지지 않는다는 조항, 손해배상 상한",
    },
    "unilateral_change": {
        "label": "일방적 변경·서비스 중단",
        "hint": "사전 고지 없는 약관 변경, 동의 간주, 임의 서비스 중단·계정 정지",
    },
    "content_rights": {
        "label": "콘텐츠 권리·이용 허락",
        "hint": "사용자 게시물의 무상·영구 이용, 2차 활용, AI 학습 활용",
    },
    "dispute_jurisdiction": {
        "label": "분쟁 해결·관할",
        "hint": "회사 소재지 법원 전속 관할, 강제 중재, 집단소송 포기, 외국법 적용",
    },
    "other_important": {
        "label": "기타 중요 조항",
        "hint": "연령 제한, 계정 양도 금지, 이용 제한 사유 등 알아 두면 좋은 조항",
    },
}

RISK_LEVELS = {"high": "높음", "medium": "보통", "low": "낮음"}

DISCLAIMER = "이 결과는 AI가 만든 참고용 분석이며 법률 자문이 아닙니다. 중요한 결정 전에는 원문을 직접 확인하세요."


def category_guide() -> str:
    return "\n".join(f"- {k} ({v['label']}): {v['hint']}" for k, v in CATEGORIES.items())

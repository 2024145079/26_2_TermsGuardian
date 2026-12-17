"""LLM 없이 실행되는 테스트. 에이전트는 정해진 순서로 도구를 부르는 가짜 모델로 검증한다.

실행: backend 폴더에서  pytest -q
"""
import json
from pathlib import Path

import pytest
from fastapi.testclient import TestClient

from app import agent as agent_mod
from app.agent import AgentInput, run_agent
from app.collectors import CollectError, from_client_text, parse_html
from app.compare import compare
from app.textutil import find_quote, search

SAMPLE = (Path(__file__).parent.parent / "eval" / "samples" / "sample_terms.txt").read_text(encoding="utf-8")


# ------------------------------------------------------------ 인용 검증·검색
def test_find_quote_exact_and_whitespace():
    q = "정기 결제는 회원이 해지하기 전까지   매월 같은 날 자동으로 갱신됩니다."
    m = find_quote(SAMPLE, q)
    assert m and m.score == 1.0
    assert "자동으로 갱신됩니다" in SAMPLE[m.start:m.end]


def test_find_quote_fuzzy():
    # 한두 글자 다른 인용(LLM 이 조사를 바꾼 경우)
    q = "회사는 마케팅 및 맞춤형 광고를 위해서 회원의 이름, 연락처, 시청 기록을 제휴사에 제공할 수 있습니다."
    m = find_quote(SAMPLE, q)
    assert m is not None and 0.85 <= m.score < 1.0


def test_find_quote_rejects_hallucination():
    assert find_quote(SAMPLE, "회원은 언제든지 전액 환불을 받을 수 있습니다.") is None


def test_search():
    hits = search(SAMPLE, "환불")
    assert len(hits) >= 2
    assert all(SAMPLE[h["start"]:h["end"]] == "환불" for h in hits)


# ------------------------------------------------------------ 수집기
def test_parse_html_selectors_and_links():
    html = """<html><head><title>이용약관</title></head><body>
    <nav>메뉴</nav><div id="terms"><h2>제1조(목적)</h2><p>이 약관은 목적을 정합니다.</p>
    <p>회사는 환불하지 않습니다.</p></div><a href="/privacy.pdf">개인정보 처리방침</a></body></html>"""
    doc = parse_html(html, "https://example.com/terms")
    assert doc.title == "이용약관"
    assert "메뉴" not in doc.full_text
    assert "https://example.com/privacy.pdf" in doc.links
    m = find_quote(doc.full_text, "회사는 환불하지 않습니다.")
    loc = doc.locator_at(m.start, m.end)
    assert loc["type"] == "html" and loc["selector"].startswith("#terms")
    assert "#:~:text=" in loc["text_fragment_url"]


def test_ocr_blocks_merge_bbox():
    doc = from_client_text("ocr", None, [
        {"text": "제4조(환불) 결제일로부터 7일이", "bbox": [10, 100, 300, 20]},
        {"text": "지나면 환불되지 않습니다.", "bbox": [10, 122, 200, 20]},
    ])
    m = find_quote(doc.full_text, "7일이 지나면 환불되지 않습니다")
    loc = doc.locator_at(m.start, m.end)
    assert loc["bbox"] == [10, 100, 300, 42]


# ------------------------------------------------------------ 에이전트
class ScriptedModel:
    """미리 정한 도구 호출을 순서대로 내보내는 가짜 LLM."""

    def __init__(self, script):
        self.script = list(script)
        self.seen = []

    def __call__(self, messages, tools):
        self.seen.append(messages[-1])
        name, args = self.script.pop(0)
        return {"role": "assistant", "content": None, "tool_calls": [
            {"id": f"c{len(self.seen)}", "type": "function",
             "function": {"name": name, "arguments": json.dumps(args, ensure_ascii=False)}}]}


def _finding(quote, cat="refund_cancellation"):
    return {"category": cat, "risk_level": "high", "title": "t", "explanation": "e", "quote": quote}


def test_agent_self_verification_retry():
    bad = _finding("환불은 절대 불가능합니다.")  # 원문에 없는 인용
    good = _finding("결제일로부터 7일이 지나거나 콘텐츠를 1회 이상 재생한 경우에는 환불되지 않습니다.")
    model = ScriptedModel([
        ("use_client_text", {}),
        ("read_document", {"offset": 0}),
        ("submit_analysis", {"summary": "s", "findings": [bad]}),
        ("submit_analysis", {"summary": "s", "findings": [good]}),
    ])
    doc = from_client_text("share", SAMPLE, None)
    events = list(run_agent(AgentInput(client_doc=doc, model=model)))
    result = events[-1]["result"]
    assert result["status"] == "completed"
    assert result["findings"][0]["verified"] is True
    assert any(e["stage"] == "verifying" for e in events)
    # 두 번째 제출 전에 에이전트가 '찾지 못함' 안내를 받았는지
    assert "not_found" in model.seen[3]["content"]


def test_agent_requests_screen_capture_when_collection_fails():
    def failing_fetch(url):
        raise CollectError("403")

    model = ScriptedModel([
        ("fetch_url", {"url": "https://example.com/terms"}),
        ("request_screen_capture", {"reason": "로그인이 필요한 페이지"}),
    ])
    events = list(run_agent(AgentInput(url="https://example.com/terms", model=model, fetcher=failing_fetch)))
    assert events[-1]["result"]["status"] == "needs_screen_capture"


def test_agent_no_findings_message():
    model = ScriptedModel([("use_client_text", {}), ("submit_analysis", {"summary": "s", "findings": []})])
    doc = from_client_text("text", SAMPLE, None)
    result = list(run_agent(AgentInput(client_doc=doc, model=model)))[-1]["result"]
    assert result["message"].startswith("설정된 탐지 기준에서")


# ------------------------------------------------------------ 변경 비교
def test_compare_detects_important_change():
    new = SAMPLE.replace("7일이 지나거나", "3일이 지나거나").replace("제9조(관할 법원)", "제9조(관할 법원)\n중재로 해결합니다.\n")
    new += "\n제10조(위치정보)\n회사는 위치 정보를 수집합니다.\n"
    r = compare(SAMPLE, new)
    assert r["important_changed"]
    assert r["counts"]["modified"] >= 1 and r["counts"]["added"] == 1


# ------------------------------------------------------------ API
def test_api_analyze(monkeypatch):
    good = _finding("회사는 운영상 필요한 경우 사전 통지 없이 서비스의 전부 또는 일부를 중단할 수 있습니다.", "unilateral_change")
    monkeypatch.setattr(agent_mod, "openai_chat_model", lambda: ScriptedModel([
        ("use_client_text", {}), ("submit_analysis", {"summary": "s", "findings": [good]})]))
    from app.main import app

    client = TestClient(app)
    r = client.post("/api/analyze", json={"text": SAMPLE, "source_type": "share"})
    assert r.status_code == 200
    body = r.json()
    assert body["findings"][0]["location"]["locator"]["type"] == "share"

    monkeypatch.setattr(agent_mod, "openai_chat_model", lambda: ScriptedModel([
        ("use_client_text", {}), ("submit_analysis", {"summary": "s", "findings": [good]})]))
    r = client.post("/api/analyze/stream", json={"text": SAMPLE})
    lines = [json.loads(x) for x in r.text.strip().splitlines()]
    assert lines[0]["type"] == "step" and lines[-1]["type"] == "result"

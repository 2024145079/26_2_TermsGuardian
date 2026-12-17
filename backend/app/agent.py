"""TermsGuardian 에이전트.

LLM 이 정해진 순서대로 처리하는 것이 아니라, 상황을 보고 도구를 골라 쓴다.

  1) 수집: fetch_url / use_client_text 중 무엇으로 원문을 얻을지 판단하고,
     결과가 부실하면 문서 안의 PDF·약관 링크를 따라가거나 화면 공유를 요청한다.
  2) 읽기: read_document 로 긴 약관을 나눠 읽고, search_text 로 특정 조항을 찾는다.
  3) 제출: submit_analysis 로 결과를 낸다.
  4) 자기 검증: 서버가 인용문을 원문과 대조하고, 못 찾은 인용문은 에이전트에게
     되돌려 보내 원문 그대로 다시 인용하게 한다.

run_agent() 는 진행 이벤트를 하나씩 yield 하는 제너레이터다.
앱은 이 이벤트로 '수집 중 → 분석 중 → 검증 중' 상태를 보여 준다.
"""
from __future__ import annotations

import json
import logging
import os
from dataclasses import dataclass, field
from typing import Any, Callable, Iterator, Protocol

from .categories import CATEGORIES, DISCLAIMER, RISK_LEVELS, category_guide
from .collectors import CollectError, fetch_url
from .document import Document
from .textutil import find_quote, search

log = logging.getLogger(__name__)

MAX_STEPS = 16
MAX_VERIFY_RETRIES = 2
READ_CHUNK = 12000
MIN_USEFUL_CHARS = 300


# ------------------------------------------------------------------ LLM 연결
class ChatModel(Protocol):
    def __call__(self, messages: list[dict], tools: list[dict]) -> dict: ...


def openai_chat_model(model: str | None = None) -> ChatModel:
    """OpenAI Chat Completions 의 도구 호출(function calling)을 쓰는 모델."""
    from openai import OpenAI

    client = OpenAI()  # OPENAI_API_KEY 환경 변수를 읽는다
    model_name = model or os.getenv("OPENAI_MODEL", "gpt-4.1-mini")

    def call(messages: list[dict], tools: list[dict]) -> dict:
        resp = client.chat.completions.create(
            model=model_name, messages=messages, tools=tools, tool_choice="auto"
        )
        msg = resp.choices[0].message
        out: dict[str, Any] = {"role": "assistant", "content": msg.content}
        if msg.tool_calls:
            out["tool_calls"] = [
                {
                    "id": tc.id,
                    "type": "function",
                    "function": {"name": tc.function.name, "arguments": tc.function.arguments},
                }
                for tc in msg.tool_calls
            ]
        return out

    return call


# ------------------------------------------------------------------ 도구 정의
def _tool(name: str, description: str, properties: dict, required: list[str]) -> dict:
    return {
        "type": "function",
        "function": {
            "name": name,
            "description": description,
            "parameters": {"type": "object", "properties": properties, "required": required},
        },
    }


FINDING_SCHEMA = {
    "type": "object",
    "properties": {
        "category": {"type": "string", "enum": list(CATEGORIES)},
        "risk_level": {"type": "string", "enum": list(RISK_LEVELS)},
        "title": {"type": "string", "description": "조항을 한 줄로 요약한 제목"},
        "explanation": {
            "type": "string",
            "description": "중학생도 이해할 수 있는 쉬운 설명 2~3문장. 사용자에게 어떤 영향이 있는지 포함",
        },
        "quote": {
            "type": "string",
            "description": "근거가 되는 원문 문장을 한 글자도 바꾸지 않고 그대로 복사. 1~2문장, 300자 이내",
        },
    },
    "required": ["category", "risk_level", "title", "explanation", "quote"],
}


def build_tools(has_client_text: bool) -> list[dict]:
    tools = [
        _tool(
            "fetch_url",
            "URL 의 약관 원문을 수집한다. HTML 과 PDF 를 자동 구분한다. 결과에 글자 수, 미리보기, 문서 안의 약관/PDF 링크가 포함된다.",
            {"url": {"type": "string"}},
            ["url"],
        ),
        _tool(
            "read_document",
            f"현재 로드된 원문을 offset 부터 최대 {READ_CHUNK}자 읽는다. 긴 약관은 next_offset 으로 끝까지 나눠 읽는다.",
            {"offset": {"type": "integer", "minimum": 0}},
            ["offset"],
        ),
        _tool(
            "search_text",
            "현재 원문에서 키워드를 검색해 일치 위치와 문맥을 돌려준다. 예: '환불', '자동 갱신', '제3자'.",
            {"query": {"type": "string"}},
            ["query"],
        ),
        _tool(
            "request_screen_capture",
            "자동 수집과 앱이 보낸 텍스트로 모두 원문을 얻지 못했을 때만 사용한다. 사용자에게 화면 공유(OCR) 허가를 요청하고 작업을 멈춘다.",
            {"reason": {"type": "string"}},
            ["reason"],
        ),
        _tool(
            "submit_analysis",
            "분석 결과를 제출한다. 서버가 모든 quote 를 원문과 대조하며, 찾지 못한 인용문은 수정 요청이 돌아온다.",
            {
                "summary": {"type": "string", "description": "약관 전체를 3문장 이내로 요약"},
                "findings": {"type": "array", "items": FINDING_SCHEMA},
            },
            ["summary", "findings"],
        ),
    ]
    if has_client_text:
        tools.insert(
            1,
            _tool(
                "use_client_text",
                "앱이 보낸 텍스트(공유하기·접근성·OCR·직접 입력)를 원문으로 사용한다.",
                {},
                [],
            ),
        )
    return tools


SYSTEM_PROMPT = f"""너는 TermsGuardian 이라는 약관 분석 에이전트다.
사용자가 동의하려는 약관에서 주의해야 할 조항을 찾아 쉬운 말로 설명하고, 근거가 되는 원문 위치를 알려 준다.

[작업 방법]
1. 원문 확보
   - URL 이 있으면 fetch_url 을 먼저 시도한다.
   - 결과가 {MIN_USEFUL_CHARS}자 미만이거나 로그인/목차 페이지처럼 약관 본문이 아니면,
     결과의 links 중 약관 본문이나 PDF 로 보이는 링크를 한두 개 더 시도한다.
   - 앱이 보낸 텍스트가 있으면 use_client_text 로 사용할 수 있다. URL 수집 결과가 더 부실하면 이쪽을 쓴다.
   - 그래도 원문이 없을 때만 request_screen_capture 를 호출한다.
2. 읽기: read_document 로 원문을 처음부터 끝까지 읽는다. 필요하면 search_text 로 키워드를 확인한다.
3. 분류 기준(카테고리 키: 설명)
{category_guide()}
   위험도: high(사용자에게 금전·권리상 불이익이 크거나 예상하기 어려움), medium(알아 두어야 함), low(일반적이지만 참고).
4. submit_analysis 로 제출한다.
   - quote 는 원문에서 그대로 복사한다. 요약하거나 고쳐 쓰면 검증에 실패한다.
   - 같은 조항을 중복해서 넣지 않는다. 보통 5~15개가 적당하다.
   - 주의할 조항이 정말 없으면 findings 를 빈 배열로 제출한다.
5. 검증 실패 안내를 받으면 해당 인용문을 search_text 로 찾아 원문 그대로 고쳐서 다시 제출한다.

모든 설명은 한국어로 쓴다. 법률 자문처럼 단정하지 말고 '~할 수 있습니다'처럼 표현한다.
"""


# ------------------------------------------------------------------ 에이전트 실행
@dataclass
class AgentInput:
    url: str | None = None
    client_doc: Document | None = None  # 앱이 보낸 텍스트로 만든 문서
    model: ChatModel | None = None
    fetcher: Callable[[str], Document] = fetch_url


@dataclass
class _State:
    doc: Document | None = None
    verify_retries: int = 0
    collected_by: list[str] = field(default_factory=list)


def _event(kind: str, stage: str, message: str, **data: Any) -> dict:
    return {"type": kind, "stage": stage, "message": message, **data}


def run_agent(inp: AgentInput) -> Iterator[dict]:
    model = inp.model or openai_chat_model()
    state = _State()
    tools = build_tools(inp.client_doc is not None)

    first = ["다음 약관을 분석해 줘."]
    if inp.url:
        first.append(f"- URL: {inp.url}")
    if inp.client_doc:
        d = inp.client_doc
        first.append(
            f"- 앱이 보낸 텍스트: 수집 방식={d.source_type}, {len(d.full_text)}자, "
            f"미리보기=\"{d.full_text[:200]}\""
        )
    if not inp.url and not inp.client_doc:
        yield _event("result", "failed", "분석할 URL 이나 텍스트가 없습니다.", result=_failed("입력 없음"))
        return

    messages: list[dict] = [
        {"role": "system", "content": SYSTEM_PROMPT},
        {"role": "user", "content": "\n".join(first)},
    ]
    yield _event("step", "collecting", "약관 원문을 확보하는 중입니다.")

    nudges = 0
    for _ in range(MAX_STEPS):
        reply = model(messages, tools)
        messages.append(reply)
        calls = reply.get("tool_calls") or []
        if not calls:
            nudges += 1
            if nudges > 2:
                break
            messages.append(
                {"role": "user", "content": "결과는 반드시 submit_analysis 도구로 제출해 줘."}
            )
            continue

        for call in calls:
            name = call["function"]["name"]
            try:
                args = json.loads(call["function"].get("arguments") or "{}")
            except json.JSONDecodeError:
                args = {}
            outcome = _dispatch(name, args, inp, state)
            for ev in outcome.events:
                yield ev
            if outcome.final is not None:
                yield outcome.final
                return
            messages.append(
                {
                    "role": "tool",
                    "tool_call_id": call["id"],
                    "content": json.dumps(outcome.tool_result, ensure_ascii=False),
                }
            )

    yield _event(
        "result", "failed", "분석을 끝내지 못했습니다. 다시 시도해 주세요.", result=_failed("단계 초과")
    )


@dataclass
class _Outcome:
    tool_result: Any = None
    events: list[dict] = field(default_factory=list)
    final: dict | None = None


def _dispatch(name: str, args: dict, inp: AgentInput, st: _State) -> _Outcome:
    if name == "fetch_url":
        url = str(args.get("url", ""))
        try:
            doc = inp.fetcher(url)
        except CollectError as e:
            return _Outcome(
                {"ok": False, "error": str(e)},
                [_event("step", "collecting", f"자동 수집 실패: {e}", method="fetch_url")],
            )
        useful = len(doc.full_text) >= MIN_USEFUL_CHARS
        if useful or st.doc is None or len(doc.full_text) > len(st.doc.full_text):
            st.doc = doc
        st.collected_by.append(doc.source_type)
        return _Outcome(
            {
                "ok": True,
                "source_type": doc.source_type,
                "title": doc.title,
                "char_count": len(doc.full_text),
                "too_short": not useful,
                "preview": doc.full_text[:600],
                "links": doc.links,
            },
            [
                _event(
                    "step",
                    "collecting",
                    f"{'PDF' if doc.source_type == 'pdf' else '웹 페이지'}에서 {len(doc.full_text):,}자를 수집했습니다.",
                    method=doc.source_type,
                    char_count=len(doc.full_text),
                )
            ],
        )

    if name == "use_client_text":
        if inp.client_doc is None:
            return _Outcome({"ok": False, "error": "앱이 보낸 텍스트가 없습니다."})
        st.doc = inp.client_doc
        st.collected_by.append(inp.client_doc.source_type)
        n = len(inp.client_doc.full_text)
        return _Outcome(
            {"ok": True, "char_count": n, "preview": inp.client_doc.full_text[:600]},
            [_event("step", "collecting", f"앱이 보낸 텍스트 {n:,}자를 사용합니다.", method=inp.client_doc.source_type, char_count=n)],
        )

    if name == "read_document":
        if st.doc is None:
            return _Outcome({"ok": False, "error": "아직 로드된 원문이 없습니다."})
        off = max(0, int(args.get("offset", 0)))
        text = st.doc.full_text
        chunk = text[off : off + READ_CHUNK]
        nxt = off + READ_CHUNK if off + READ_CHUNK < len(text) else None
        return _Outcome(
            {"offset": off, "text": chunk, "next_offset": nxt, "total": len(text)},
            [_event("step", "analyzing", f"원문을 읽는 중입니다 ({min(off + READ_CHUNK, len(text)):,}/{len(text):,}자).")],
        )

    if name == "search_text":
        if st.doc is None:
            return _Outcome({"ok": False, "error": "아직 로드된 원문이 없습니다."})
        hits = search(st.doc.full_text, str(args.get("query", "")), limit=10)
        return _Outcome({"count": len(hits), "matches": hits})

    if name == "request_screen_capture":
        reason = str(args.get("reason", ""))
        return _Outcome(
            final=_event(
                "result",
                "needs_screen_capture",
                "자동으로 읽을 수 없습니다. 화면 공유로 분석할까요?",
                result={"status": "needs_screen_capture", "message": reason, "disclaimer": DISCLAIMER},
            )
        )

    if name == "submit_analysis":
        return _handle_submit(args, st)

    return _Outcome({"ok": False, "error": f"알 수 없는 도구: {name}"})


def _handle_submit(args: dict, st: _State) -> _Outcome:
    if st.doc is None:
        return _Outcome({"ok": False, "error": "원문을 먼저 확보해야 합니다."})
    doc = st.doc
    raw = args.get("findings") or []
    findings: list[dict] = []
    failed: list[dict] = []
    seen: set[tuple[int, int]] = set()

    for i, f in enumerate(raw):
        quote = str(f.get("quote", ""))
        m = find_quote(doc.full_text, quote)
        if m and (m.start, m.end) in seen:
            continue  # 같은 원문을 가리키는 중복 결과 제거
        item = {
            "id": f"f{i + 1}",
            "category": f.get("category", "other_important"),
            "category_label": CATEGORIES.get(f.get("category", ""), CATEGORIES["other_important"])["label"],
            "risk_level": f.get("risk_level", "medium") if f.get("risk_level") in RISK_LEVELS else "medium",
            "title": f.get("title", ""),
            "explanation": f.get("explanation", ""),
            "quote": quote,
            "verified": m is not None,
            "match_score": m.score if m else None,
            "location": None,
        }
        if m:
            seen.add((m.start, m.end))
            item["quote"] = doc.full_text[m.start : m.end]  # 화면에는 실제 원문을 표시
            item["location"] = {"start": m.start, "end": m.end, "locator": doc.locator_at(m.start, m.end)}
        else:
            failed.append({"index": i, "title": item["title"], "quote": quote})
        findings.append(item)

    if failed and st.verify_retries < MAX_VERIFY_RETRIES:
        st.verify_retries += 1
        return _Outcome(
            {
                "ok": False,
                "error": "다음 인용문을 원문에서 찾지 못했습니다. search_text 로 실제 문장을 찾아 그대로 복사한 뒤 전체 결과를 다시 제출하세요.",
                "not_found": failed,
            },
            [_event("step", "verifying", f"근거 문장 {len(failed)}개를 원문과 다시 대조하는 중입니다.")],
        )

    order = {"high": 0, "medium": 1, "low": 2}
    findings.sort(key=lambda x: (not x["verified"], order[x["risk_level"]]))
    result = {
        "status": "completed",
        "message": "약관 분석이 완료되었습니다." if findings else "설정된 탐지 기준에서 주의 조항이 발견되지 않았습니다.",
        "summary": args.get("summary", ""),
        "document": {**doc.summary(), "text": doc.full_text},
        "findings": findings,
        "stats": {
            "total": len(findings),
            "verified": sum(1 for f in findings if f["verified"]),
            "high": sum(1 for f in findings if f["risk_level"] == "high"),
        },
        "collected_by": st.collected_by,
        "disclaimer": DISCLAIMER,
    }
    return _Outcome(
        events=[_event("step", "verifying", "근거 문장 대조를 마쳤습니다.")],
        final=_event("result", "completed", result["message"], result=result),
    )


def _failed(reason: str) -> dict:
    return {"status": "failed", "message": reason, "disclaimer": DISCLAIMER}

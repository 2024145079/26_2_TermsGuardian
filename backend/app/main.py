"""TermsGuardian 백엔드 API.

실행:  uvicorn app.main:app --host 0.0.0.0 --port 8000
문서:  http://localhost:8000/docs
"""
from __future__ import annotations

import json
import logging
import os
from typing import Any, Iterator, Literal

from dotenv import load_dotenv
from fastapi import Depends, FastAPI, Header, HTTPException
from fastapi.responses import StreamingResponse
from pydantic import BaseModel, Field

from .agent import AgentInput, run_agent
from .categories import CATEGORIES, DISCLAIMER
from .collectors import CollectError, fetch_url, from_client_text
from .compare import compare
from .textutil import search

load_dotenv()  # backend/.env 의 OPENAI_API_KEY 등을 읽는다
logging.basicConfig(level=os.getenv("LOG_LEVEL", "INFO"))
app = FastAPI(title="TermsGuardian API", version="1.0.0")

# 앱과 서버가 공유하는 간단한 토큰. 비워 두면 검사하지 않는다(로컬 개발용).
APP_TOKEN = os.getenv("TG_APP_TOKEN", "")
MAX_TEXT = 300_000


def check_token(x_app_token: str | None = Header(default=None)) -> None:
    if APP_TOKEN and x_app_token != APP_TOKEN:
        raise HTTPException(status_code=401, detail="잘못된 앱 토큰입니다.")


class TextBlock(BaseModel):
    text: str
    bbox: list[int] | None = Field(default=None, description="OCR 좌표 [x, y, width, height]")
    frame: int | None = None
    node_index: int | None = None
    view_id: str | None = None
    screen_width: int | None = None
    screen_height: int | None = None


class AnalyzeRequest(BaseModel):
    url: str | None = None
    text: str | None = Field(default=None, max_length=MAX_TEXT)
    blocks: list[TextBlock] | None = None
    source_type: Literal["text", "share", "accessibility", "ocr"] = "text"
    title: str | None = None
    package_name: str | None = None


class SearchRequest(BaseModel):
    text: str = Field(max_length=MAX_TEXT)
    query: str


class CompareRequest(BaseModel):
    old_text: str = Field(max_length=MAX_TEXT)
    new_text: str = Field(max_length=MAX_TEXT)


def _agent_input(req: AnalyzeRequest) -> AgentInput:
    client_doc = None
    if req.text or req.blocks:
        client_doc = from_client_text(
            req.source_type,
            req.text,
            [b.model_dump() for b in req.blocks] if req.blocks else None,
            title=req.title,
            source_url=req.url,
            package_name=req.package_name,
        )
    return AgentInput(url=req.url, client_doc=client_doc)


@app.get("/health")
def health() -> dict:
    return {"ok": True, "llm_configured": bool(os.getenv("OPENAI_API_KEY"))}


@app.get("/api/categories")
def categories() -> dict:
    return {"categories": CATEGORIES, "disclaimer": DISCLAIMER}


@app.post("/api/analyze", dependencies=[Depends(check_token)])
def analyze(req: AnalyzeRequest) -> dict[str, Any]:
    """에이전트를 끝까지 실행하고 최종 결과만 돌려준다."""
    final: dict[str, Any] | None = None
    steps = []
    for ev in run_agent(_agent_input(req)):
        if ev["type"] == "result":
            final = ev["result"]
        else:
            steps.append(ev)
    assert final is not None
    final["steps"] = steps
    return final


@app.post("/api/analyze/stream", dependencies=[Depends(check_token)])
def analyze_stream(req: AnalyzeRequest) -> StreamingResponse:
    """진행 이벤트를 한 줄에 하나씩(NDJSON) 보낸다. 앱이 연결을 끊으면(중지 버튼) 작업도 멈춘다."""
    inp = _agent_input(req)

    def gen() -> Iterator[str]:
        try:
            for ev in run_agent(inp):
                yield json.dumps(ev, ensure_ascii=False) + "\n"
        except Exception as e:  # LLM·네트워크 오류도 앱이 이해할 수 있는 형태로
            logging.exception("analyze failed")
            yield json.dumps(
                {"type": "result", "stage": "failed", "message": "분석 중 오류가 발생했습니다.",
                 "result": {"status": "failed", "message": str(e), "disclaimer": DISCLAIMER}},
                ensure_ascii=False,
            ) + "\n"

    return StreamingResponse(gen(), media_type="application/x-ndjson")


class CollectRequest(BaseModel):
    url: str


@app.post("/api/collect", dependencies=[Depends(check_token)])
def collect_api(req: CollectRequest) -> dict:
    """LLM 없이 원문만 수집한다. 앱의 주기적 변경 확인(WorkManager)이 사용한다."""
    try:
        doc = fetch_url(req.url)
    except CollectError as e:
        raise HTTPException(status_code=422, detail=str(e)) from e
    return {"document": {**doc.summary(), "text": doc.full_text}}


@app.post("/api/search", dependencies=[Depends(check_token)])
def search_api(req: SearchRequest) -> dict:
    hits = search(req.text, req.query)
    return {"count": len(hits), "matches": hits}


@app.post("/api/compare", dependencies=[Depends(check_token)])
def compare_api(req: CompareRequest) -> dict:
    return compare(req.old_text, req.new_text)

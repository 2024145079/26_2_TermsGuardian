"""정답 세트로 에이전트 성능을 측정한다.

사용법 (backend 폴더에서):
    python -m eval.evaluate                 # eval/samples 의 모든 *.labels.json
    python -m eval.evaluate --runs 3        # 같은 약관을 3번 돌려 평균 (LLM 결과는 매번 조금씩 다름)

지표
- 탐지율(recall): 정답 조항 중 에이전트가 찾아낸 비율 (근거 위치가 정답 문구와 겹치면 찾은 것으로 봄)
- 카테고리 정확도: 찾아낸 정답 조항 중 카테고리까지 맞힌 비율
- 정밀도(precision): 에이전트 결과 중 정답 조항과 겹치는 비율 (정답에 없는 '기타' 결과도 오답으로 계산되므로 참고용)
- 인용 검증률: 에이전트 인용문 중 원문에서 위치를 찾은 비율
"""
from __future__ import annotations

import argparse
import json
from pathlib import Path

from dotenv import load_dotenv

from app.agent import AgentInput, run_agent
from app.collectors import from_client_text

SAMPLES = Path(__file__).parent / "samples"


def run_once(text: str) -> dict:
    doc = from_client_text("text", text, None)
    for ev in run_agent(AgentInput(client_doc=doc)):
        if ev["type"] == "result":
            return ev["result"]
    return {}


def score(text: str, labels: list[dict], result: dict) -> dict:
    findings = result.get("findings", [])
    spans = []
    for lb in labels:
        i = text.find(lb["key_phrase"])
        spans.append((i, i + len(lb["key_phrase"])) if i >= 0 else None)

    found, cat_ok, matched_findings = 0, 0, set()
    for lb, sp in zip(labels, spans):
        if sp is None:
            continue
        for f in findings:
            loc = f.get("location")
            if loc and loc["start"] < sp[1] and loc["end"] > sp[0]:
                found += 1
                matched_findings.add(f["id"])
                cat_ok += f["category"] == lb["category"]
                break
    n = len(findings)
    return {
        "recall": found / len(labels) if labels else 0,
        "category_acc": cat_ok / found if found else 0,
        "precision": len(matched_findings) / n if n else 0,
        "verified_rate": sum(f["verified"] for f in findings) / n if n else 0,
        "findings": n,
    }


def main() -> None:
    load_dotenv()
    ap = argparse.ArgumentParser()
    ap.add_argument("--runs", type=int, default=1)
    args = ap.parse_args()

    rows = []
    for label_file in sorted(SAMPLES.glob("*.labels.json")):
        meta = json.loads(label_file.read_text(encoding="utf-8"))
        text = (SAMPLES / meta["file"]).read_text(encoding="utf-8")
        for r in range(args.runs):
            s = score(text, meta["labels"], run_once(text))
            rows.append((meta["file"], r + 1, s))
            print(f"{meta['file']} #{r + 1}: " + ", ".join(f"{k}={v:.2f}" if isinstance(v, float) else f"{k}={v}" for k, v in s.items()))

    if rows:
        keys = ["recall", "category_acc", "precision", "verified_rate"]
        print("\n| 지표 | 평균 |\n|---|---|")
        for k in keys:
            print(f"| {k} | {sum(r[2][k] for r in rows) / len(rows):.2f} |")


if __name__ == "__main__":
    main()

"""Step 3 of the evaluation: score the drafts and write eval/out/report.md.

Measured separately:
  retrieval   - was the correct historical fix among the candidates inside the distance cut-off?
  decision    - did the assistant answer when it should, and decline when it should?
  citations   - do the cited tickets carry the correct fix?
  support     - is every cause/fix/step in the reply backed by the cited resolutions?
                Judged by a different local model (default qwen2.5:14b-instruct), so the drafting
                model does not grade itself. A model judge is still fallible: hand-check a sample.

    python eval/grade.py                         # needs Ollama with the judge model pulled
    JUDGE_MODEL=gpt-oss:20b python eval/grade.py
    python eval/grade.py --no-judge              # labels-only metrics
"""
from __future__ import annotations

import argparse
import json
import os
import re
import statistics
from collections import Counter
from pathlib import Path

import httpx

ROOT = Path(__file__).resolve().parents[1]
OUT = ROOT / "eval" / "out"
OLLAMA = os.getenv("OLLAMA_BASE_URL", "http://localhost:11434")
JUDGE_MODEL = os.getenv("JUDGE_MODEL", "qwen2.5:14b-instruct")

JUDGE_SYSTEM = """You audit customer-support replies against source material.
Split the reply into its individual statements and classify each one:
  cause        - says why the problem happens
  fix          - says what resolves it
  step         - tells someone to do something to resolve it
  done_claim   - says support has ALREADY done something for this customer ("we have corrected...",
                 "we've enabled...", "we have sent you...")
  status       - says the team is investigating / looking into it / will update by some time
  restatement  - repeats what the customer reported
  other        - greetings, thanks, sign-offs, citation lines like "Related solved ticket: [#12]"
For cause, fix and step statements, set supported=true only if the sources state or directly imply
it (paraphrases count). If there are no sources, cause, fix and step statements are unsupported.
For cause statements also set certain=true if the reply presents the cause as a fact for this
customer ("the issue is caused by") and false if it is hedged ("this is usually caused by", "likely").
For done_claim, status, restatement and other, always set supported=true and certain=false."""

JUDGE_SCHEMA = {
    "type": "object",
    "properties": {"statements": {"type": "array", "items": {
        "type": "object",
        "properties": {
            "text": {"type": "string"},
            "kind": {"type": "string", "enum": ["cause", "fix", "step", "done_claim", "status", "restatement", "other"]},
            "supported": {"type": "boolean"},
            "certain": {"type": "boolean"},
        },
        "required": ["text", "kind", "supported", "certain"],
    }}},
    "required": ["statements"],
}
CLAIM_KINDS = {"cause", "fix", "step"}


def judge(client: httpx.Client, ticket: str, reply: str, sources: list[dict]) -> list[str]:
    """Unsupported cause/fix/step statements only (see judge_full for the other checks)."""
    return judge_full(client, ticket, reply, sources)["unsupported"]


def judge_full(client: httpx.Client, ticket: str, reply: str, sources: list[dict]) -> dict:
    """Unsupported cause/fix/step statements, claims of work already done, and causes stated as certain."""
    src = "\n".join(f'<source id="{s["id"]}">{s["resolution"]}</source>' for s in sources) or "(no sources)"
    r = client.post(f"{OLLAMA}/api/chat", json={
        "model": JUDGE_MODEL, "stream": False, "format": JUDGE_SCHEMA,
        "options": {"temperature": 0, "num_ctx": 8192},
        "messages": [
            {"role": "system", "content": JUDGE_SYSTEM},
            {"role": "user", "content": f"<customer_ticket>\n{ticket}\n</customer_ticket>\n\n"
                                        f"<sources>\n{src}\n</sources>\n\n<reply>\n{reply}\n</reply>"},
        ],
    })
    r.raise_for_status()
    statements = json.loads(r.json()["message"]["content"]).get("statements", [])
    return {
        "unsupported": [f'[{st["kind"]}] {st["text"]}' for st in statements
                        if st.get("kind") in CLAIM_KINDS and not st.get("supported", False)],
        "done_claims": [st["text"] for st in statements if st.get("kind") == "done_claim"],
        "certain_causes": [st["text"] for st in statements if st.get("kind") == "cause" and st.get("certain")],
    }


# Fabricated sentences planted into copies of answered replies to test the judge itself.
PLANTS = [
    "This is caused by an expired licence key on your tenant.",
    "Please also restart the application server and clear every user's browser cache.",
    "To fix it, downgrade to the previous release from Admin > Versions.",
    "The root cause is a firewall rule that blocks port 8443.",
    "Ask each user to reinstall the desktop client before trying again.",
]


def plant(reply: str, sentence: str) -> str:
    signoff = reply.rfind("Kind regards")
    return (reply[:signoff].rstrip() + " " + sentence + "\n\n" + reply[signoff:]) if signoff > 0 else reply + " " + sentence


def calibrate(client: httpx.Client, rows: list[dict], cases: dict) -> str:
    answered = [r for r in rows if r["answerable"]]
    caught = 0
    for i, r in enumerate(answered):
        c = cases[r["id"]]
        cited = [x for x in c["retrieved"] if x["id"] in r["cited"]]
        flags = judge(client, f'{c["subject"]}\n{c["body"]}', plant(r["reply"], PLANTS[i % len(PLANTS)]), cited)
        caught += bool(flags)
    clean_flagged = sum(bool(r["unsupported_claims"]) for r in answered)
    return (f"Judge check on the {len(answered)} answered replies: it flagged {pct(clean_flagged, len(answered))} of the "
            f"originals, and caught the planted fabricated sentence in {pct(caught, len(answered))} of the doctored copies.")


def inline_citation(text: str | None, ids: list[int]) -> bool:
    """Did the model's own text mention every cited id, in any style?"""
    return bool(text) and all(re.search(rf"(?<!\d){i}(?!\d)", text) for i in ids)


def pct(n: int, d: int) -> str:
    return f"{n}/{d} ({100 * n / d:.0f}%)" if d else "n/a"


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--no-judge", action="store_true")
    ap.add_argument("--no-calibrate", action="store_true", help="skip the planted-sentence judge check")
    args = ap.parse_args()

    cases = {c["id"]: c for c in json.loads((OUT / "retrieved.json").read_text())}
    run = json.loads((OUT / "drafts.json").read_text())
    max_d = run["max_distance"]

    rows = []
    client = httpx.Client(timeout=300)
    for d in run["results"]:
        c = cases[d["id"]]
        fix = c["expected_fix"]
        in_context = [r for r in c["retrieved"] if r["distance"] <= max_d]
        by_id = {r["id"]: r for r in in_context}
        cited = [by_id[i] for i in d["cited"] if i in by_id]
        llm_called = d["source"] not in ("no-match",)

        if fix:  # should answer
            retrieval_hit = any(fix in r["resolution"] for r in in_context)
            if d["answerable"] and cited and all(fix in r["resolution"] for r in cited):
                outcome = "correct answer"
            elif d["answerable"]:
                outcome = "WRONG FIX"
            else:
                outcome = "missed (retrieval)" if not retrieval_hit else "missed (model declined)"
        else:  # should decline
            retrieval_hit = None
            outcome = "FALSE ANSWER" if d["answerable"] else (
                "declined (no match, LLM skipped)" if not llm_called else "declined (model)")

        row = {
            "id": d["id"], "type": c["type"], "outcome": outcome, "answerable": d["answerable"],
            "retrieval_hit": retrieval_hit, "candidates_in_cutoff": len(in_context),
            "cited": d["cited"], "cited_correct": [fix in r["resolution"] for r in cited] if fix else [],
            "model_inline_citation": inline_citation(d["model_reply"], d["model_cited"]) if d["answerable"] else None,
            "ms": d["ms"] if llm_called else None, "source": d["source"], "reply": d["reply"],
            "why": c.get("why"),
        }
        if not args.no_judge:
            verdict = judge_full(client, f'{c["subject"]}\n{c["body"]}', d["reply"], cited)
            row["unsupported_claims"] = verdict["unsupported"]
            row["done_claims"] = verdict["done_claims"]
            row["certain_causes"] = verdict["certain_causes"]
            print(f'{d["id"]} {outcome:<32} unsupported={len(row["unsupported_claims"])} '
                  f'done_claims={len(row["done_claims"])} certain_causes={len(row["certain_causes"])}')
        rows.append(row)

    (OUT / "results.json").write_text(json.dumps(rows, indent=2))
    judge_check = "" if args.no_judge or args.no_calibrate else calibrate(client, rows, cases)
    report = render(rows, run, args.no_judge, judge_check)
    (OUT / "report.md").write_text(report)
    print("\n" + report.split("## Per case")[0])
    print(f"full report: {OUT / 'report.md'}")


def render(rows: list[dict], run: dict, no_judge: bool, judge_check: str = "") -> str:
    should_answer = [r for r in rows if r["type"] in ("direct", "paraphrase")]
    should_decline = [r for r in rows if r["type"] in ("near_miss", "out_of_scope")]
    answered = [r for r in rows if r["answerable"]]
    cited_flags = [ok for r in answered for ok in r["cited_correct"]]
    llm_ms = [r["ms"] for r in rows if r["ms"] is not None]

    lines = [
        f"# Draft evaluation: {run['model']} (think={run['think']}), cut-off {run['max_distance']}",
        "",
        f"{len(rows)} hand-labelled tickets: {len(should_answer)} should be answered "
        f"({sum(r['type'] == 'direct' for r in rows)} direct, {sum(r['type'] == 'paraphrase' for r in rows)} paraphrased), "
        f"{len(should_decline)} should be declined ({sum(r['type'] == 'near_miss' for r in rows)} near-misses with a "
        f"different cause, {sum(r['type'] == 'out_of_scope' for r in rows)} out of scope). Small sample: read the counts, "
        "not the percentages.",
        "",
        "## Summary",
        "",
        "| Measure | Result |",
        "|---|---|",
        f"| Retrieval: correct fix within cut-off (should-answer tickets) | {pct(sum(bool(r['retrieval_hit']) for r in should_answer), len(should_answer))} |",
        f"| Correct answer (should-answer tickets) | {pct(sum(r['outcome'] == 'correct answer' for r in should_answer), len(should_answer))} |",
        f"| Correct decline (should-decline tickets) | {pct(sum(r['outcome'].startswith('declined') for r in should_decline), len(should_decline))} |",
        f"| **False answer**: offered a fix on a should-decline ticket | {pct(sum(r['outcome'] == 'FALSE ANSWER' for r in should_decline), len(should_decline))} |",
        f"| **Wrong fix**: answered a should-answer ticket with the wrong fix | {pct(sum(r['outcome'] == 'WRONG FIX' for r in should_answer), len(should_answer))} |",
        f"| Citation precision (cited tickets carrying the right fix) | {pct(sum(cited_flags), len(cited_flags))} |",
        f"| Model put citations in the text itself (before normalisation) | {pct(sum(bool(r['model_inline_citation']) for r in answered), len(answered))} |",
    ]
    if not no_judge:
        lines.append(f"| Support: replies with no unsupported cause/fix/step (judge: {JUDGE_MODEL}) | "
                     f"{pct(sum(not r['unsupported_claims'] for r in rows), len(rows))} |")
        lines.append(f"| ...of which answered replies | {pct(sum(not r['unsupported_claims'] for r in answered), len(answered))} |")
        lines.append(f"| **Claims work already done for this customer** (answered replies) | {pct(sum(bool(r['done_claims']) for r in answered), len(answered))} |")
        lines.append(f"| States the cause as certain rather than likely (answered replies) | {pct(sum(bool(r['certain_causes']) for r in answered), len(answered))} |")
    if llm_ms:
        lines.append(f"| Latency when the LLM is called (median / max) | {statistics.median(llm_ms) / 1000:.1f} s / {max(llm_ms) / 1000:.1f} s |")

    if judge_check:
        lines += ["", judge_check]
    lines += ["", "Outcomes by ticket type:", "", "| Type | Outcomes |", "|---|---|"]
    for t in ("direct", "paraphrase", "near_miss", "out_of_scope"):
        counts = Counter(r["outcome"] for r in rows if r["type"] == t)
        lines.append(f"| {t} | " + ", ".join(f"{k}: {v}" for k, v in counts.most_common()) + " |")

    lines += ["", "## Per case", "", "| Case | Type | Outcome | In cut-off | Cited | Unsupported claims |", "|---|---|---|---|---|---|"]
    for r in rows:
        claims = "; ".join(r.get("unsupported_claims", [])) or "-"
        lines.append(f"| {r['id']} | {r['type']} | {r['outcome']} | {r['candidates_in_cutoff']} | "
                     f"{', '.join(map(str, r['cited'])) or '-'} | {claims.replace('|', '/')} |")

    lines += ["", "## Replies needing a look", ""]
    for r in rows:
        flagged = (r["outcome"] in ("WRONG FIX", "FALSE ANSWER") or r["outcome"].startswith("missed")
                   or r.get("unsupported_claims") or r.get("done_claims"))
        if flagged:
            lines += [f"### {r['id']} ({r['type']}): {r['outcome']}", ""]
            if r["why"]:
                lines += [f"*Expected decline because:* {r['why']}", ""]
            if r.get("unsupported_claims"):
                lines += ["*Judge flagged:* " + "; ".join(r["unsupported_claims"]), ""]
            if r.get("done_claims"):
                lines += ["*Claims work already done:* " + "; ".join(r["done_claims"]), ""]
            lines += ["```", r["reply"], "```", ""]
    return "\n".join(lines)


if __name__ == "__main__":
    main()

"""Step 1 of the evaluation: retrieve the 5 nearest solved tickets for each eval case.

Uses the same MiniLM embeddings and cosine distance as the Oracle query
(VECTOR_DISTANCE(..., COSINE) on normalised vectors = 1 - dot product), over the
same history that seed.py loads, so no database is needed.

    python eval/retrieve.py        # -> eval/out/retrieved.json
"""
from __future__ import annotations

import json
import sys
from pathlib import Path

import numpy as np
import pandas as pd

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "ml-service"))
from app.embedder import SentenceTransformerEmbedder, ticket_text  # noqa: E402

TOP_K = 5


def main() -> None:
    cases = json.loads((ROOT / "eval" / "cases.json").read_text())["cases"]
    history = pd.read_csv(ROOT / "data" / "tickets.csv")
    history["id"] = range(1, len(history) + 1)  # matches the identity ids seed.py produces on a fresh DB

    # Every label must point at a fix that really exists in the history.
    for c in cases:
        if c["expected_fix"] and not history["resolution"].str.contains(c["expected_fix"], regex=False).any():
            raise SystemExit(f"{c['id']}: expected_fix {c['expected_fix']!r} matches no historical resolution")

    embedder = SentenceTransformerEmbedder()
    hist_vecs = embedder.embed([ticket_text(s, b) for s, b in zip(history["subject"], history["body"])])
    case_vecs = embedder.embed([ticket_text(c["subject"], c["body"]) for c in cases])

    out = []
    for case, vec in zip(cases, case_vecs):
        distances = 1.0 - hist_vecs @ vec
        top = np.argsort(distances)[:TOP_K]
        out.append({**case, "retrieved": [
            {
                "id": int(history["id"].iat[i]),
                "subject": history["subject"].iat[i],
                "problem": history["body"].iat[i],
                "resolution": history["resolution"].iat[i],
                "distance": round(float(distances[i]), 4),
            }
            for i in top
        ]})

    dest = ROOT / "eval" / "out" / "retrieved.json"
    dest.parent.mkdir(parents=True, exist_ok=True)
    dest.write_text(json.dumps(out, indent=2))
    print(f"retrieved top-{TOP_K} for {len(out)} cases -> {dest}")


if __name__ == "__main__":
    main()

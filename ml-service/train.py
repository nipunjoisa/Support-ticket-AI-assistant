"""Train and compare priority classifiers, then save the better one.

    python train.py                          # data/tickets.csv -> models/
    python train.py --data ../data/tickets.csv --select tfidf

Model A: TF-IDF (1-2 grams) + logistic regression  - fast, transparent baseline.
Model B: MiniLM sentence embeddings + logistic regression.

Both are scored on the same stratified 20% hold-out. The winner (by macro-F1,
since priority classes are imbalanced) is saved to models/priority_model.joblib
and every number is written to models/metrics.json.
"""
from __future__ import annotations

import argparse
import json
import time
from pathlib import Path

import pandas as pd
from sklearn.metrics import accuracy_score, classification_report, f1_score
from sklearn.model_selection import train_test_split

from app.embedder import SentenceTransformerEmbedder, ticket_text
from app.priority import PRIORITIES, PriorityModel, build_embedding_classifier, build_tfidf_model

HERE = Path(__file__).resolve().parent


def find_default_data() -> Path:
    for candidate in (HERE.parent / "data" / "tickets.csv", HERE / "data" / "tickets.csv"):
        if candidate.exists():
            return candidate
    return HERE.parent / "data" / "tickets.csv"


def score(name: str, y_true, y_pred, seconds: float) -> dict:
    report = classification_report(y_true, y_pred, labels=PRIORITIES, output_dict=True, zero_division=0)
    return {
        "model": name,
        "accuracy": round(accuracy_score(y_true, y_pred), 4),
        "macro_f1": round(f1_score(y_true, y_pred, average="macro"), 4),
        "per_class_f1": {p: round(report[p]["f1-score"], 4) for p in PRIORITIES},
        "train_seconds": round(seconds, 2),
    }


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--data", type=Path, default=find_default_data())
    parser.add_argument("--out", type=Path, default=HERE / "models")
    parser.add_argument("--select", choices=["best", "tfidf", "embedding"], default="best")
    args = parser.parse_args()

    df = pd.read_csv(args.data)
    texts = [ticket_text(s, b) for s, b in zip(df["subject"], df["body"])]
    labels = df["priority"].tolist()
    x_train, x_test, y_train, y_test = train_test_split(
        texts, labels, test_size=0.2, stratify=labels, random_state=42
    )
    print(f"{len(x_train)} train / {len(x_test)} test tickets from {args.data}")

    # A: TF-IDF baseline
    t0 = time.perf_counter()
    tfidf = build_tfidf_model().fit(x_train, y_train)
    tfidf_metrics = score("tfidf_logreg", y_test, tfidf.predict(x_test), time.perf_counter() - t0)

    # B: embeddings + logistic regression
    embedder = SentenceTransformerEmbedder()
    t0 = time.perf_counter()
    e_train, e_test = embedder.embed(x_train), embedder.embed(x_test)
    emb_clf = build_embedding_classifier().fit(e_train, y_train)
    emb_metrics = score("minilm_logreg", y_test, emb_clf.predict(e_test), time.perf_counter() - t0)

    results = [tfidf_metrics, emb_metrics]
    print(f"\n{'model':<16}{'accuracy':>10}{'macro F1':>10}{'train s':>9}   per-class F1")
    for r in results:
        per_class = "  ".join(f"{k[:4]} {v:.2f}" for k, v in r["per_class_f1"].items())
        print(f"{r['model']:<16}{r['accuracy']:>10.3f}{r['macro_f1']:>10.3f}{r['train_seconds']:>9.1f}   {per_class}")

    if args.select == "best":
        chosen = "tfidf" if tfidf_metrics["macro_f1"] >= emb_metrics["macro_f1"] else "embedding"
    else:
        chosen = args.select

    # Refit the chosen model on all data before saving.
    if chosen == "tfidf":
        model = PriorityModel("tfidf", build_tfidf_model().fit(texts, labels))
    else:
        model = PriorityModel("embedding", build_embedding_classifier().fit(embedder.embed(texts), labels), embedder)

    model_path = args.out / "priority_model.joblib"
    model.save(model_path)
    (args.out / "metrics.json").write_text(
        json.dumps({"data": str(args.data.name), "n_train": len(x_train), "n_test": len(x_test),
                    "selected": chosen, "results": results}, indent=2)
    )
    print(f"\nselected: {chosen}  ->  {model_path}")


if __name__ == "__main__":
    main()

"""Priority classifiers: a TF-IDF baseline and an embedding-based model."""
from __future__ import annotations

from dataclasses import dataclass
from pathlib import Path
from typing import Sequence

import joblib
import numpy as np
from sklearn.feature_extraction.text import TfidfVectorizer
from sklearn.linear_model import LogisticRegression
from sklearn.pipeline import Pipeline, make_pipeline

from .embedder import Embedder

PRIORITIES = ["LOW", "MEDIUM", "HIGH", "CRITICAL"]


def build_tfidf_model() -> Pipeline:
    return make_pipeline(
        TfidfVectorizer(ngram_range=(1, 2), min_df=2, sublinear_tf=True, strip_accents="unicode"),
        LogisticRegression(max_iter=2000, C=4.0, class_weight="balanced"),
    )


def build_embedding_classifier() -> LogisticRegression:
    return LogisticRegression(max_iter=2000, C=4.0, class_weight="balanced")


@dataclass
class Prediction:
    priority: str
    confidence: float
    probabilities: dict[str, float]


class PriorityModel:
    """Wraps whichever classifier won in train.py behind one predict() call.

    kind == "tfidf":     `estimator` is a text Pipeline, fed raw strings.
    kind == "embedding": `estimator` is a LogisticRegression, fed embeddings.
    """

    def __init__(self, kind: str, estimator, embedder: Embedder | None = None) -> None:
        if kind not in ("tfidf", "embedding"):
            raise ValueError(f"unknown model kind {kind!r}")
        if kind == "embedding" and embedder is None:
            raise ValueError("embedding model needs an embedder")
        self.kind = kind
        self.estimator = estimator
        self.embedder = embedder

    def predict(self, texts: Sequence[str], embeddings: np.ndarray | None = None) -> list[Prediction]:
        if self.kind == "tfidf":
            proba = self.estimator.predict_proba(list(texts))
        else:
            features = embeddings if embeddings is not None else self.embedder.embed(texts)
            proba = self.estimator.predict_proba(features)

        classes = list(self.estimator.classes_)
        results = []
        for row in proba:
            probs = {c: float(p) for c, p in zip(classes, row)}
            best = max(probs, key=probs.get)
            results.append(Prediction(best, round(probs[best], 4), probs))
        return results

    # Persistence ---------------------------------------------------------
    def save(self, path: Path) -> None:
        path.parent.mkdir(parents=True, exist_ok=True)
        joblib.dump({"kind": self.kind, "estimator": self.estimator}, path)

    @classmethod
    def load(cls, path: Path, embedder: Embedder | None = None) -> "PriorityModel":
        blob = joblib.load(path)
        return cls(blob["kind"], blob["estimator"], embedder)

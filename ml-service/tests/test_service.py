"""API and model tests. Uses a hashing fake embedder so no model download is needed."""
from __future__ import annotations

import hashlib
import sys
from pathlib import Path

import numpy as np
import pandas as pd
import pytest
from fastapi.testclient import TestClient
from sklearn.metrics import f1_score
from sklearn.model_selection import train_test_split

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

from app.embedder import EMBEDDING_DIM, ticket_text  # noqa: E402
from app.main import create_app  # noqa: E402
from app.priority import PRIORITIES, PriorityModel, build_tfidf_model  # noqa: E402

DATA = Path(__file__).resolve().parents[2] / "data" / "tickets.csv"


class FakeEmbedder:
    dim = EMBEDDING_DIM

    def embed(self, texts):
        rows = []
        for t in texts:
            seed = int.from_bytes(hashlib.sha256(t.encode()).digest()[:4], "little")
            v = np.random.default_rng(seed).standard_normal(self.dim).astype(np.float32)
            rows.append(v / np.linalg.norm(v))
        return np.stack(rows)


@pytest.fixture(scope="module")
def dataset():
    df = pd.read_csv(DATA)
    texts = [ticket_text(s, b) for s, b in zip(df["subject"], df["body"])]
    return texts, df["priority"].tolist()


@pytest.fixture(scope="module")
def client(dataset):
    texts, labels = dataset
    model = PriorityModel("tfidf", build_tfidf_model().fit(texts, labels))
    with TestClient(create_app(model=model, embedder=FakeEmbedder())) as c:
        yield c


def test_tfidf_baseline_beats_chance_by_a_wide_margin(dataset):
    texts, labels = dataset
    x_tr, x_te, y_tr, y_te = train_test_split(texts, labels, test_size=0.2, stratify=labels, random_state=0)
    pred = build_tfidf_model().fit(x_tr, y_tr).predict(x_te)
    assert f1_score(y_te, pred, average="macro") > 0.65  # chance is ~0.25


def test_health(client):
    body = client.get("/health").json()
    assert body == {"status": "ok", "model": "tfidf", "embedding_dim": EMBEDDING_DIM}


def test_analyze_returns_priority_and_embedding(client):
    r = client.post("/analyze", json={
        "subject": "Invoice approval fails after go-live",
        "body": "Invoices never reach the approver. Production is down for all users.",
    })
    assert r.status_code == 200
    body = r.json()
    assert body["priority"] in PRIORITIES
    assert body["priority"] == "CRITICAL"
    assert 0 < body["confidence"] <= 1
    assert sum(body["probabilities"].values()) == pytest.approx(1.0, abs=1e-6)
    assert len(body["embedding"]) == EMBEDDING_DIM
    assert np.linalg.norm(body["embedding"]) == pytest.approx(1.0, abs=1e-4)


def test_low_impact_question_is_low_priority(client):
    r = client.post("/predict", json={
        "subject": "How to add a column to a report",
        "body": "Can we add the cost centre column? Just a question when you have time.",
    })
    assert r.json()["priority"] == "LOW"
    assert "embedding" not in r.json()


@pytest.mark.parametrize("payload", [
    {"subject": "", "body": "x"},
    {"subject": "x"},
    {"subject": "x" * 201, "body": "y"},
])
def test_invalid_ticket_rejected(client, payload):
    assert client.post("/analyze", json=payload).status_code == 422


def test_embed_batch(client):
    r = client.post("/embed", json={"texts": ["a", "b", "c"]})
    assert r.status_code == 200
    assert r.json()["dim"] == EMBEDDING_DIM
    assert len(r.json()["embeddings"]) == 3


def test_embed_rejects_blank(client):
    assert client.post("/embed", json={"texts": ["ok", "  "]}).status_code == 422


def test_model_round_trip(tmp_path, dataset):
    texts, labels = dataset
    model = PriorityModel("tfidf", build_tfidf_model().fit(texts[:300], labels[:300]))
    model.save(tmp_path / "m.joblib")
    loaded = PriorityModel.load(tmp_path / "m.joblib")
    assert loaded.predict(texts[:5])[0].priority == model.predict(texts[:5])[0].priority

"""FastAPI service: priority prediction + embeddings for the Spring Boot API."""
from __future__ import annotations

import logging
import os
from contextlib import asynccontextmanager
from pathlib import Path

from fastapi import FastAPI, HTTPException
from pydantic import BaseModel, Field

from .embedder import Embedder, SentenceTransformerEmbedder, ticket_text
from .priority import PriorityModel

log = logging.getLogger("ml-service")

MODEL_PATH = Path(os.getenv("PRIORITY_MODEL_PATH", Path(__file__).resolve().parent.parent / "models" / "priority_model.joblib"))


# --- request / response models -------------------------------------------------
class TicketIn(BaseModel):
    subject: str = Field(min_length=1, max_length=200)
    body: str = Field(min_length=1, max_length=10_000)


class PredictionOut(BaseModel):
    priority: str
    confidence: float
    probabilities: dict[str, float]
    model: str


class AnalyzeOut(PredictionOut):
    embedding: list[float]


class EmbedIn(BaseModel):
    texts: list[str] = Field(min_length=1, max_length=256)


class EmbedOut(BaseModel):
    dim: int
    embeddings: list[list[float]]


# --- app factory ---------------------------------------------------------------
def create_app(model: PriorityModel | None = None, embedder: Embedder | None = None) -> FastAPI:
    """Pass `model`/`embedder` in tests; in production they are loaded at startup."""

    @asynccontextmanager
    async def lifespan(app: FastAPI):
        if app.state.embedder is None:
            log.info("loading embedding model")
            app.state.embedder = SentenceTransformerEmbedder()
        if app.state.model is None:
            if not MODEL_PATH.exists():
                raise RuntimeError(f"No trained model at {MODEL_PATH}. Run `python train.py` first.")
            app.state.model = PriorityModel.load(MODEL_PATH, app.state.embedder)
            log.info("loaded %s priority model from %s", app.state.model.kind, MODEL_PATH)
        yield

    app = FastAPI(title="Ticket ML service", version="1.0.0", lifespan=lifespan)
    app.state.model = model
    app.state.embedder = embedder

    @app.get("/health")
    def health() -> dict:
        return {
            "status": "ok",
            "model": app.state.model.kind,
            "embedding_dim": app.state.embedder.dim,
        }

    def _predict(ticket: TicketIn, with_embedding: bool):
        text = ticket_text(ticket.subject, ticket.body)
        embedding = app.state.embedder.embed([text])
        prediction = app.state.model.predict([text], embeddings=embedding)[0]
        out = {
            "priority": prediction.priority,
            "confidence": prediction.confidence,
            "probabilities": prediction.probabilities,
            "model": app.state.model.kind,
        }
        if with_embedding:
            out["embedding"] = embedding[0].tolist()
        return out

    @app.post("/predict", response_model=PredictionOut)
    def predict(ticket: TicketIn):
        return _predict(ticket, with_embedding=False)

    @app.post("/analyze", response_model=AnalyzeOut)
    def analyze(ticket: TicketIn):
        """Priority and embedding in one round trip; this is what the Java API calls."""
        return _predict(ticket, with_embedding=True)

    @app.post("/embed", response_model=EmbedOut)
    def embed(req: EmbedIn):
        if any(not t.strip() for t in req.texts):
            raise HTTPException(status_code=422, detail="texts must not be blank")
        vectors = app.state.embedder.embed(req.texts)
        return {"dim": int(vectors.shape[1]), "embeddings": vectors.tolist()}

    return app


app = create_app()

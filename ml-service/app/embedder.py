"""Sentence embeddings used for both similarity search and the embedding-based classifier."""
from __future__ import annotations

import os
from typing import Protocol, Sequence

import numpy as np

DEFAULT_MODEL = "sentence-transformers/all-MiniLM-L6-v2"
EMBEDDING_DIM = 384  # must match VECTOR(384, FLOAT32) in db/sql/01_schema.sql


class Embedder(Protocol):
    dim: int

    def embed(self, texts: Sequence[str]) -> np.ndarray:
        """Return an (n, dim) float32 array of L2-normalised embeddings."""


class SentenceTransformerEmbedder:
    def __init__(self, model_name: str | None = None) -> None:
        from sentence_transformers import SentenceTransformer  # heavy import, keep lazy

        self.model_name = model_name or os.getenv("EMBEDDING_MODEL", DEFAULT_MODEL)
        self._model = SentenceTransformer(self.model_name, device="cpu")
        self.dim = self._model.get_sentence_embedding_dimension()
        if self.dim != EMBEDDING_DIM:
            raise ValueError(
                f"{self.model_name} produces {self.dim}-dim vectors but the database column is "
                f"VECTOR({EMBEDDING_DIM}). Change both together."
            )

    def embed(self, texts: Sequence[str]) -> np.ndarray:
        vectors = self._model.encode(
            list(texts), batch_size=64, normalize_embeddings=True, show_progress_bar=False
        )
        return np.asarray(vectors, dtype=np.float32)


def ticket_text(subject: str, body: str) -> str:
    """The single string we classify and embed for a ticket."""
    return f"{subject.strip()}. {body.strip()}"

"""Load historical solved tickets into Oracle with their embeddings.

Each row goes through the same PL/SQL package the API uses:
ticket_pkg.create_ticket (status NEW) then ticket_pkg.resolve_ticket (status SOLVED,
resolution stored), so the audit log is populated too.

    python seed.py                       # uses ORACLE_* env vars
    python seed.py --data ../data/tickets.csv --limit 200

Skips the load if historical tickets are already present (safe to re-run).
"""
from __future__ import annotations

import argparse
import array
import os
import time
from pathlib import Path

import oracledb
import pandas as pd

from app.embedder import SentenceTransformerEmbedder, ticket_text

HERE = Path(__file__).resolve().parent


def connect(retries: int = 30) -> oracledb.Connection:
    dsn = os.getenv("ORACLE_DSN", "localhost:1521/FREEPDB1")
    user = os.getenv("ORACLE_USER", "tickets")
    password = os.getenv("ORACLE_PASSWORD", "tickets")
    for attempt in range(1, retries + 1):
        try:
            return oracledb.connect(user=user, password=password, dsn=dsn)
        except oracledb.Error as exc:
            print(f"waiting for Oracle at {dsn} ({attempt}/{retries}): {exc}")
            time.sleep(5)
    raise SystemExit("Oracle did not become available")


def main() -> None:
    default_data = next((p for p in (HERE.parent / "data" / "tickets.csv", HERE / "data" / "tickets.csv") if p.exists()),
                        HERE.parent / "data" / "tickets.csv")
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--data", type=Path, default=default_data)
    parser.add_argument("--limit", type=int, default=None)
    args = parser.parse_args()

    conn = connect()
    with conn.cursor() as cur:
        cur.execute("SELECT COUNT(*) FROM tickets WHERE external_ref LIKE 'SYN-%'")
        (existing,) = cur.fetchone()
    if existing:
        print(f"{existing} historical tickets already loaded; nothing to do.")
        return

    df = pd.read_csv(args.data)
    if args.limit:
        df = df.head(args.limit)
    texts = [ticket_text(s, b) for s, b in zip(df["subject"], df["body"])]

    print(f"embedding {len(texts)} tickets ...")
    vectors = SentenceTransformerEmbedder().embed(texts)

    print("inserting via ticket_pkg ...")
    with conn.cursor() as cur:
        ticket_id = cur.var(int)
        for row, vec in zip(df.itertuples(index=False), vectors):
            cur.callproc("ticket_pkg.create_ticket", [
                row.external_ref, row.subject, row.body, "Historical import", row.category,
                row.priority, None, array.array("f", vec), "seed", ticket_id,
            ])
            cur.callproc("ticket_pkg.resolve_ticket", [ticket_id.getvalue(), row.resolution, "seed"])
    conn.commit()
    print(f"loaded {len(df)} solved tickets.")


if __name__ == "__main__":
    main()

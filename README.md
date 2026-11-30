# Support-ticket assistant

A customer submits a ticket such as *"invoice approval fails after go-live"*. The app predicts its
priority, finds similar solved tickets with a vector search in Oracle, and drafts a reply that cites
them, using a **local LLM through Ollama** (`gpt-oss:20b` by default), so ticket data never leaves the machine. A support engineer edits and approves the reply, and the approved ticket becomes searchable
history for the next one.

```
 Browser UI ──► Spring Boot API ──► Python ML service    (priority + 384-d embedding)
  (submit,         │   │
   review,         │   └──────────► Ollama: gpt-oss:20b  (grounded draft, JSON schema output; runs natively on the Mac)
   approve)        ▼
              Oracle Database 23ai Free
              tickets (VECTOR column) · resolutions · ticket_audit · ticket_pkg (PL/SQL)
```

| Part | What it does | Skills shown |
|---|---|---|
| Oracle Database Free | Stores tickets, resolutions, audit log and embeddings in a native `VECTOR(384, FLOAT32)` column; ranks with `VECTOR_DISTANCE` | SQL, Oracle |
| PL/SQL `ticket_pkg` | Every write: validates input, enforces the status lifecycle, writes the audit log | PL/SQL |
| Python (FastAPI) | Predicts priority, creates embeddings; compares TF-IDF vs embedding classifiers | AI/ML, Python |
| Java (Spring Boot) | REST API, orchestration, validation, error handling, grounding checks | Java, OOP, REST |
| LLM (Ollama, gpt-oss:20b; Claude optional) | Drafts the reply from the retrieved tickets only, or says it can't | GenAI, prompting, local LLMs |
| Static UI | Submit, review, edit, approve | Customer use case |

## The flow

1. **`POST /tickets`** with a subject and body.
2. The API calls the ML service's **`/analyze`**, which returns a priority, a confidence score and a normalised 384-d MiniLM embedding.
3. The ticket is stored through **`ticket_pkg.create_ticket`** (status `NEW`, audit row written).
4. A **vector query** fetches the 5 closest `SOLVED` tickets. Matches with cosine distance above `0.5` are dropped.
5. The tickets that remain go to the **local LLM**, which must return `{reply, cited_ticket_ids, answerable}` matching a JSON schema. The API then:
   - drops any citation that wasn't in the retrieved set;
   - marks a draft that cites nothing as *not answerable*;
   - stores the draft with `ticket_pkg.save_draft` (`DRAFTED`).
6. If no ticket is close enough, the LLM is **not called**. The draft becomes a holding reply that promises an update within the priority's response target (1 hour for CRITICAL … 3 business days for LOW).
7. A human edits the reply and **approves** it (`ticket_pkg.resolve_ticket` → `SOLVED`). The reply is saved as the resolution, so it can be cited for future tickets.

The vector search runs entirely inside Oracle. The query embedding is read from the new ticket's own row in a subquery, so it never travels back to Java:

```sql
SELECT t.id, t.subject, t.body, r.resolution_text,
       VECTOR_DISTANCE(t.embedding, q.embedding, COSINE) AS distance
  FROM tickets t
  JOIN resolutions r ON r.ticket_id = t.id
 CROSS JOIN (SELECT embedding FROM tickets WHERE id = :new_ticket) q
 WHERE t.status = 'SOLVED' AND t.id <> :new_ticket
 ORDER BY distance
 FETCH FIRST 5 ROWS ONLY;
```

## Quick start (Docker)

Requires:

- **Docker Desktop** for Apple Silicon, with about 8 GB of memory (Settings → Resources). The `gvenzl/oracle-free` image runs natively on ARM64.
- **Ollama running natively on the Mac**, not in Docker. On a Mac, Docker can't use the GPU, so a model inside a container runs several times slower. `gpt-oss:20b` needs about 13 GB of RAM on top of Docker's 8 GB, so plan on a 32 GB Mac. On 16 GB, see [Choosing the model](#choosing-the-model).

```bash
brew install ollama            # or install the Ollama app
ollama serve                   # skip if the Ollama app is already running
ollama pull gpt-oss:20b        # ~13 GB, once

cp .env.example .env
docker compose up --build
```

The API container reaches Ollama at `http://host.docker.internal:11434`. If the API log says
*"Ollama not reachable"*, start Ollama with `OLLAMA_HOST=0.0.0.0 ollama serve`.

On first start:

1. **Oracle** initialises and runs [db/init/00_init.sh](db/init/00_init.sh), which creates the schema and PL/SQL package. This takes a few minutes.
2. **`ml`** trains the classifier at image build time.
3. **`seed`** embeds the 1,500 historical tickets in [data/tickets.csv](data/tickets.csv) and loads them through `ticket_pkg`.
4. **`api`** starts.

Open **http://localhost:8080** once `api` is up.

Try these tickets:

| Subject | Body | What happens |
|---|---|---|
| Invoice approval fails after go-live | Since go-live invoices never reach the approver. Our whole finance team is blocked. | HIGH priority; draft cites the approval-hierarchy fix |
| Can't sign in | Everyone is bounced back to the login page since IT renewed the IdP certificate. Production is down for all users. | CRITICAL; cites the SSO certificate tickets |
| Mobile app crashes on startup | The iOS app crashes right after the splash screen. | No close match, so no LLM call and a holding reply |

**If Ollama is not running**, the app still works end to end: drafts quote the closest solved
ticket's resolution and are labelled *template*. The same template is the automatic fallback if the
model call fails, times out or returns output that can't be parsed. The reviewer can always see which
source wrote the draft. The first draft after a restart is slower because Ollama loads the model into
memory. The app then keeps it loaded for 30 minutes.

### Choosing the model

All settings are environment variables (see [.env.example](.env.example)):

| Variable | Default | Notes |
|---|---|---|
| `LLM_PROVIDER` | `ollama` | `ollama`, `anthropic` (Claude via API, needs `ANTHROPIC_API_KEY`) or `none` (template drafts only) |
| `OLLAMA_MODEL` | `gpt-oss:20b` | Any model you have pulled. For 16 GB Macs, try a smaller one such as `qwen3:8b` |
| `OLLAMA_THINK` | `low` | gpt-oss reasoning effort (`low`/`medium`/`high`). Set it empty for models without reasoning levels |
| `OLLAMA_TIMEOUT` | `180s` | Allows for a cold model load |
| `OLLAMA_BASE_URL` | `http://host.docker.internal:11434` | Use `http://localhost:11434` when running the API outside Docker |

## API

| Method | Path | Purpose | Errors |
|---|---|---|---|
| `POST` | `/tickets` | Create a ticket, predict its priority, draft a reply → `201` + `Location` | `400` validation, `503` ML/DB down |
| `GET` | `/tickets?status=DRAFTED&limit=50` | Live queue, newest first (imported history excluded) | `400` bad limit |
| `GET` | `/tickets/{id}` | Ticket, draft, cited tickets, similar tickets, audit trail | `404` |
| `POST` | `/tickets/{id}/draft` | Regenerate the draft | `404`, `409` if solved |
| `POST` | `/tickets/{id}/approve` | `{reply, approvedBy}` → resolution stored, `SOLVED` | `400`, `404`, `409` |

Errors are RFC 9457 `application/problem+json`. Exceptions raised in PL/SQL (`ORA-20001/2/3`) are mapped to `409`/`404`/`400`.

```bash
curl -s -X POST localhost:8080/tickets -H 'Content-Type: application/json' \
  -d '{"subject":"Invoice approval fails after go-live","body":"Approvers see nothing. Finance team blocked.","customer":"Acme"}'
```

## ML: priority model comparison

[ml-service/train.py](ml-service/train.py) trains both models on the same stratified 80/20 split. It keeps the one with the better macro-F1 (the classes are imbalanced) and writes every number to `ml-service/models/metrics.json`.

| Model | Accuracy | Macro-F1 | LOW | MEDIUM | HIGH | CRITICAL |
|---|---|---|---|---|---|---|
| **TF-IDF (1–2-grams) + logistic regression** | **0.750** | **0.759** | 0.82 | 0.69 | 0.68 | 0.84 |
| MiniLM embeddings + logistic regression | 0.677 | 0.683 | 0.76 | 0.63 | 0.58 | 0.76 |

TF-IDF wins here. Priority is driven by impact phrases ("production is down", "not urgent") that
n-grams catch directly, whereas sentence embeddings mostly encode *what the ticket is about*. That
is exactly what we want for similarity search, so embeddings are used for retrieval and TF-IDF for
classification. Neither model reaches 100%, because the dataset includes ~8% label noise to imitate inconsistent human triage.

**Dataset.** [data/generate_tickets.py](data/generate_tickets.py) builds 1,500 labelled tickets, each
combining an issue type with an impact statement. To use a public dataset instead, map it to the same
CSV columns (`external_ref, subject, body, category, priority, resolution`) and rerun `train.py`
and `seed.py`. Any labelled support-ticket set with resolutions works.

**Similarity threshold.** Measured with MiniLM on this data: true matches fall at cosine distance 0.09–0.29 (paraphrases included). Unrelated tickets fall at 0.69+. `MAX_DISTANCE=0.5` sits in the gap.

## GenAI: prompt and guardrails

The prompt lives in [PromptBuilder.java](api/src/main/java/com/ticketassistant/llm/PromptBuilder.java). It is shared by [OllamaReplyDrafter.java](api/src/main/java/com/ticketassistant/llm/OllamaReplyDrafter.java) (default) and [ClaudeReplyDrafter.java](api/src/main/java/com/ticketassistant/llm/ClaudeReplyDrafter.java) (`LLM_PROVIDER=anthropic`).

- **Grounding.** The system prompt allows only the supplied resolutions. Ticket text is wrapped in XML-style sections, and `<`, `>` and `&` are escaped, so customer text can't break out of its section or pose as instructions.
- **Structured output.** Ollama gets a JSON schema in `format`, which constrains the model's output. The response is still parsed defensively (code fences and surrounding prose are stripped, and an empty reply is rejected), because local models occasionally drift. With Claude, the SDK derives the schema from the `DraftOutput` record.
- **Citation check in code.** The LLM's word is not trusted. Unknown ticket IDs are dropped, and a draft that cites nothing cannot be marked answerable. Citation styles such as "(ticket 412)" or "#412" are normalised to `[#412]`. A cited ticket that the text never mentions (gpt-oss often lists IDs only in the JSON) gets a "Related solved ticket: [#412]" line before the sign-off.
- **Failure handling.** Ollama being down, a missing model (the log says which `ollama pull` to run), timeouts, cut-off output or unparseable JSON all fall back to the template drafter. The ticket is never lost because the model failed.
- **Low temperature (0.2) and `think: low`.** Replies stay close to the source tickets, and drafts come back in seconds rather than minutes.
- **Measured with gpt-oss:20b on an M5 MacBook (32 GB), 3 runs.** Matching ticket: the correct citation each time, about 7 s per draft (13 s from a cold model load). Unrelated ticket (iOS crash vs. an invoice-approval fix): `answerable=false` with no citations each time, about 4 s. Repeat the check with `OLLAMA_LIVE=true mvn test -Dtest=OllamaLiveTest`.

## Evaluation

Two demo tickets show the pipeline works, but not how accurate it is. [eval/](eval/) measures that on
38 hand-labelled tickets: 12 direct, 10 paraphrased, 10 **near-misses** (same area, different cause,
e.g. invoices stuck because the approver left the company) and 6 out of scope. It runs the production
drafting code (`TicketService.draftFor`) with the real local model, without needing Oracle or Docker:

```bash
python eval/retrieve.py                                    # MiniLM top-5, same cosine distance as Oracle
cd api && OLLAMA_EVAL=true mvn test -Dtest=DraftEvalRunner  # drafts -> eval/out/drafts.json
cd .. && python eval/grade.py                              # metrics + judge -> eval/out/report.md
```

The aspects are measured separately: retrieval, the answer/decline decision, whether citations point at
the right fix, and what the reply claims. A second local model (qwen2.5:14b-instruct) acts as judge,
so gpt-oss doesn't grade itself.

Results with gpt-oss:20b, one run per configuration. **v1** is the original prompt. **v2** adds rules to
present causes as likely, never claim work was done for this customer, and drop steps that don't apply:

| Measure | v1, think=low | v2, think=low (default) | v2, think=medium |
|---|---|---|---|
| Correct fix in retrieved set (22 should-answer) | 21 | 21 | 21 |
| Correct answer (22 should-answer) | 21 | 21 | 21 |
| Correct decline (16 should-decline) | 15 | 15 | **16** |
| **False answer**: fix offered on a should-decline ticket | 1 (N05) | 1 (N05) | 0 |
| Wrong fix | 0 | 0 | 0 |
| Citation precision | 88/88 | 93/93 | 88/88 |
| **Claims work already done for this customer** (22 answered) | 5 | 0 | 0 |
| States the cause as certain (22 answered, judge) | 19 | 2 | not judged |
| Median / max latency per draft | 5.2 s / 9.1 s | 4.2 s / 11.3 s | 12.5 s / 50.4 s |

How to read this honestly:

- **Small sample, single runs.** 38 tickets, and each configuration was run once. Read the counts, not the percentages.
- **The v2 prompt was tuned on these same tickets**, so its scores here are optimistic. Confirm with new tickets that weren't used to write it.
- **Citations in the text come from code, not the model.** gpt-oss put 0/22 citations in the reply text itself. The visible `[#id]` references are added by the normaliser, and only point at tickets the model listed in `cited_ticket_ids`.
- **The support judge is not reliable yet.** It caught 22/22 blatant fabricated sentences planted into replies. But on identical content it flagged 0/22 v1 replies and 11/22 v2 replies, purely because v2 says "usually caused by". Its "unsupported" score swings with wording, so it is not reported as a result. Claims of completed work were checked with a phrase search plus a manual read, not only the judge. Whether replies are supported still needs human-labelled checks.
- **Known failures.** P01 (invoice approval described as "managers never see supplier bills") is a retrieval miss at distance 0.57. N05 (one remote user is slow) got the database-index fix with think=low. Several v2 replies still carry over side steps from the old ticket that the customer didn't ask about (webhooks in D08, invoice copies in D07/P06).

## Running pieces locally

```bash
# ML service
cd ml-service && python -m venv .venv && source .venv/bin/activate
pip install -r requirements.txt
python train.py && pytest -q
uvicorn app.main:app --port 8001

# API (needs Oracle on localhost:1521: `docker compose up oracle seed`)
cd api && ML_BASE_URL=http://localhost:8001 mvn spring-boot:run   # Java 21 + Maven 3.9; Ollama on localhost:11434
mvn test
```

## Tests

| Suite | What it covers |
|---|---|
| `ml-service/tests` (10, pytest) | API contract, validation (422s), embedding shape/normalisation, baseline macro-F1 > 0.65, model save/load |
| `TicketServiceTest` | Full create flow, distance filter, LLM skipped when no match, template fallback on LLM failure, citation grounding, solved-ticket guard |
| `TicketControllerTest` | 201 + Location, 400 field errors, 404, 409, 503 problem responses, bounded `limit` |
| `PromptAndTemplateTest` | Prompt contents, prompt-injection escaping, template and holding replies |
| `OllamaLiveTest` | Opt-in (`OLLAMA_LIVE=true`): the real model cites a matching ticket and declines an irrelevant one |
| `OllamaReplyDrafterTest` | Request shape (model, schema, `think`, `num_ctx`), parsing fenced or chatty JSON, cut-off output, missing model, server errors |
| `OracleErrorsTest` | `ORA-2000x` → domain exception mapping |
| `TicketRepositoryOracleTest` | **Real Oracle via Testcontainers:** schema, PL/SQL lifecycle, audit trail, vector ranking. Skipped automatically when Docker isn't available |

## Project layout

```
data/            synthetic dataset + generator
db/sql/          01_schema.sql (tables, VECTOR column), 02_ticket_pkg.sql (PL/SQL package)
db/init/         first-start hook for the Oracle container
ml-service/      FastAPI app, train.py (model comparison), seed.py (load history), tests
api/             Spring Boot: domain, ml client, llm, repository, service, web, static UI
docker-compose.yml
```

## Next steps

- Add an IVF vector index (commented in the schema) and `FETCH APPROX` once history grows past ~100k rows.
- Predict `category` too, and filter the vector search by category or product.
- Measure draft quality: build a small eval set of tickets with known-good answers, and track citation precision and the approve-without-edit rate.
- Authentication and per-agent queues.

"""Generate a synthetic, labelled support-ticket dataset.

Every ticket is built from an issue template (what broke + how it was fixed)
combined with an impact statement (how bad it is). Priority mostly follows the
impact statement, is nudged by how severe the issue type is, and ~8% of labels
are flipped to one neighbouring level to mimic inconsistent human triage. That
keeps the classification task learnable but not trivial.

Usage:
    python data/generate_tickets.py            # writes data/tickets.csv
    python data/generate_tickets.py --n 3000 --out /tmp/t.csv
"""
from __future__ import annotations

import argparse
import csv
import random
from pathlib import Path

PRIORITIES = ["LOW", "MEDIUM", "HIGH", "CRITICAL"]

# --- issue templates ----------------------------------------------------------
# severity: -1 tends to lower priority, 0 neutral, +1 tends to raise it.
ISSUES = [
    {
        "category": "Workflow",
        "severity": 1,
        "subjects": [
            "Invoice approval fails after go-live",
            "Invoices stuck in 'Pending approval'",
            "Approval workflow not routing invoices",
        ],
        "bodies": [
            "Since go-live, invoices above {amount} never reach the approver. The workflow log shows 'No approver found for rule {rule}'.",
            "Invoice approvals in {module} fail with error {err}. Approvers see nothing in their inbox.",
            "After we switched to the new approval hierarchy, invoices sit in Pending approval forever.",
        ],
        "resolution": "The approval rule referenced a cost-centre hierarchy that was not migrated at go-live. We re-ran the hierarchy sync job, re-assigned the approver group on rule {rule}, and resubmitted the stuck invoices with the 'Retry workflow' action. New invoices now route correctly.",
    },
    {
        "category": "Workflow",
        "severity": 0,
        "subjects": [
            "Purchase order approval email not sent",
            "Approvers not notified about new POs",
        ],
        "bodies": [
            "POs are approved in the system but the notification email never arrives. Checked spam folders.",
            "Approvers say they get no email when a purchase order needs approval in {module}.",
        ],
        "resolution": "Outbound notifications were blocked because the SMTP relay credentials expired. We rotated the relay password in Admin > Notifications, sent a test mail, and replayed the queued notifications from the last 48 hours.",
    },
    {
        "category": "Access",
        "severity": 1,
        "subjects": [
            "Users cannot log in after SSO change",
            "SSO login loop",
            "Login fails with SAML error",
        ],
        "bodies": [
            "Since this morning users are redirected back to the login page in a loop after entering SSO credentials.",
            "Login fails with 'SAML response signature invalid' ({err}). This started after IT renewed the IdP certificate.",
            "Nobody on the {team} team can sign in through single sign-on.",
        ],
        "resolution": "The identity provider certificate had been renewed but the new signing certificate was not uploaded to the application. We uploaded the new certificate in Security > SSO, cleared the metadata cache and confirmed login works for test users.",
    },
    {
        "category": "Access",
        "severity": -1,
        "subjects": [
            "Need access to the reporting module",
            "Request: add user to Finance role",
            "How do I reset my password?",
        ],
        "bodies": [
            "A new joiner on the {team} team needs read access to reports in {module}.",
            "Please add the user to the Finance Approver role so they can see invoices.",
            "I forgot my password and the reset link has expired.",
        ],
        "resolution": "Access is managed by your tenant administrator. We assigned the requested role via Admin > Users > Roles and sent a fresh password-reset link valid for 24 hours. Ask your admin to raise future access requests through the self-service portal.",
    },
    {
        "category": "Integration",
        "severity": 1,
        "subjects": [
            "Payments not syncing to bank",
            "Bank integration job failing",
            "Payment file rejected by bank",
        ],
        "bodies": [
            "The nightly payment export to the bank failed with {err}. No payments were sent.",
            "The bank rejected our payment file with 'invalid IBAN format' for several vendors.",
            "Payment runs complete in {module} but nothing shows up on the bank side.",
        ],
        "resolution": "The bank switched to the ISO 20022 pain.001.001.09 format and our connector was still sending version 03. We updated the payment-file format in Integration > Bank Connector, re-validated vendor IBANs and re-sent the failed batch.",
    },
    {
        "category": "Integration",
        "severity": 0,
        "subjects": [
            "CRM sync creates duplicate customers",
            "Duplicate accounts after Salesforce sync",
        ],
        "bodies": [
            "Every sync run creates a new copy of customers that already exist in {module}.",
            "We now have duplicate customer records since enabling the CRM connector.",
        ],
        "resolution": "The connector was matching customers on name instead of external ID. We switched the match key to External ID, ran the duplicate-merge utility on affected records and re-ran the sync in preview mode to confirm no new duplicates.",
    },
    {
        "category": "Performance",
        "severity": 1,
        "subjects": [
            "System very slow during month-end close",
            "Timeouts when posting journals",
            "Pages take minutes to load",
        ],
        "bodies": [
            "During month-end close, posting journals in {module} times out after 60 seconds ({err}).",
            "Every page in the application takes several minutes to load since yesterday.",
            "Batch posting of {count} journal lines never finishes.",
        ],
        "resolution": "A missing index on the journal-lines table after the last upgrade caused full table scans. We rebuilt the index, gathered fresh optimizer statistics and moved the large batch to the off-peak queue. Posting times are back to under 5 seconds.",
    },
    {
        "category": "Performance",
        "severity": -1,
        "subjects": [
            "Dashboard loads slowly in the morning",
            "Report export is slow",
        ],
        "bodies": [
            "The home dashboard takes about 20 seconds to load first thing in the morning, then it's fine.",
            "Exporting the vendor report to Excel takes a couple of minutes.",
        ],
        "resolution": "The first load warms the analytics cache, which is expected after the nightly refresh. We enabled cache pre-warming at 6am and suggested filtering the export by date range to reduce file size.",
    },
    {
        "category": "Reporting",
        "severity": 0,
        "subjects": [
            "Trial balance does not match general ledger",
            "Report totals are wrong",
            "VAT report shows incorrect amounts",
        ],
        "bodies": [
            "The trial balance in {module} is off by {amount} compared to the general ledger.",
            "Totals on the VAT report don't match the invoice register for last quarter.",
            "Our monthly report shows different numbers than the screen.",
        ],
        "resolution": "The report used a cached snapshot that excluded back-dated postings. We refreshed the reporting snapshot, enabled 'Include late postings' in the report settings and re-ran it; totals now reconcile with the ledger.",
    },
    {
        "category": "Reporting",
        "severity": -1,
        "subjects": [
            "How to add a column to a report",
            "Can we schedule a report by email?",
            "Report logo looks blurry",
        ],
        "bodies": [
            "Is it possible to add the cost centre column to the open invoices report?",
            "We'd like the aged-debt report emailed to the team every Monday.",
            "The company logo on printed reports looks pixelated.",
        ],
        "resolution": "This can be configured without a code change: open the report, choose Customize > Columns to add fields, and use Schedule > Email delivery for recurring sends. For a sharp logo, upload a PNG of at least 600px width under Branding.",
    },
    {
        "category": "Data",
        "severity": 0,
        "subjects": [
            "CSV import fails with encoding error",
            "Vendor import rejects file",
            "Data migration import errors",
        ],
        "bodies": [
            "Importing vendors from CSV fails with 'invalid byte sequence' on rows with accented names.",
            "The import wizard rejects our file with {err}.",
            "About {count} rows failed during the data migration import with no clear message.",
        ],
        "resolution": "The file was saved in Windows-1252 encoding while the importer expects UTF-8. We re-saved the file as UTF-8 (CSV UTF-8 in Excel), fixed two rows with missing mandatory fields shown in the error log, and the import completed.",
    },
    {
        "category": "Data",
        "severity": 1,
        "subjects": [
            "Records missing after go-live migration",
            "Open invoices disappeared",
        ],
        "bodies": [
            "After go-live, roughly {count} open invoices from the old system are missing.",
            "Some customer balances are zero after migration although they had open items.",
        ],
        "resolution": "Records with a blank legal-entity code were filtered out by the migration mapping. We corrected the mapping, re-ran the delta migration for the affected entities and reconciled open-item totals against the legacy system with the customer.",
    },
    {
        "category": "Configuration",
        "severity": 0,
        "subjects": [
            "Tax code not applied to invoices",
            "Wrong currency on new invoices",
            "Fiscal period closed by mistake",
        ],
        "bodies": [
            "New invoices in {module} are created without the default tax code.",
            "Invoices for EU customers are created in USD instead of EUR.",
            "Someone closed the current fiscal period and now nobody can post.",
        ],
        "resolution": "The setting was inherited from the template company created during implementation. We corrected the default on the customer group and legal entity, reopened the period where needed with an audit note, and confirmed new documents pick up the right values.",
    },
    {
        "category": "Billing",
        "severity": -1,
        "subjects": [
            "Question about our subscription invoice",
            "Request copy of last invoice",
            "Update billing contact",
        ],
        "bodies": [
            "Can you explain the extra line item on this month's subscription invoice?",
            "Please send a copy of last month's invoice for our records.",
            "Our billing contact has changed; please update it.",
        ],
        "resolution": "The extra line is the pro-rated charge for seats added mid-cycle. We emailed a copy of the invoice and updated the billing contact in the account record; future invoices will go to the new address.",
    },
    {
        "category": "Integration",
        "severity": 0,
        "subjects": [
            "API returns 429 Too Many Requests",
            "Webhook deliveries failing",
        ],
        "bodies": [
            "Our integration started receiving 429 errors from the REST API during the nightly sync.",
            "Webhook deliveries to our endpoint fail with {err} and are not retried.",
        ],
        "resolution": "The integration exceeded the 100 requests/second tenant limit. We recommended batching calls with the bulk endpoint and honouring the Retry-After header; for webhooks we re-enabled the endpoint after the customer fixed their TLS certificate and replayed failed events.",
    },
    {
        "category": "Workflow",
        "severity": -1,
        "subjects": [
            "Change approval threshold",
            "Add a second approver step",
        ],
        "bodies": [
            "We want invoices over {amount} to need a second approval. How do we set that up?",
            "Can we add the CFO as a final approver for large purchase orders?",
        ],
        "resolution": "Approval thresholds are configurable: in Workflow > Rules add a condition on amount and a second approval step assigned to the CFO role. Test the rule in sandbox before activating it in production.",
    },
]

IMPACTS = {
    "CRITICAL": [
        "Production is down for all users.",
        "This blocks our month-end close and we cannot pay suppliers.",
        "Go-live is tomorrow and this is a blocker.",
        "All {count} users are affected and business has stopped.",
        "Payroll cannot run until this is fixed.",
    ],
    "HIGH": [
        "The whole {team} team is blocked.",
        "We have no workaround and deadlines are this week.",
        "This affects most of our invoices.",
        "Several departments are impacted.",
    ],
    "MEDIUM": [
        "A few users are affected.",
        "There is a manual workaround but it takes time.",
        "It happens intermittently.",
        "Please look at this when possible.",
    ],
    "LOW": [
        "Not urgent.",
        "Just a question when you have time.",
        "Cosmetic issue only.",
        "Nice to have for next quarter.",
    ],
}

MODULES = ["Accounts Payable", "Accounts Receivable", "General Ledger", "Procurement", "Expenses", "Cash Management"]
TEAMS = ["finance", "procurement", "accounting", "treasury", "shared services"]
ERRORS = ["ERR-4012", "HTTP 500", "ORA-01403", "WF-ROUTE-404", "timeout after 60s", "HTTP 401"]
RULES = ["AP-INV-01", "AP-INV-HIGH", "PO-STD", "INV-OVER-10K"]

# Base distribution of impact levels (customers send more medium tickets than critical ones).
IMPACT_WEIGHTS = {"LOW": 0.25, "MEDIUM": 0.35, "HIGH": 0.25, "CRITICAL": 0.15}


def fill(text: str, rng: random.Random) -> str:
    return text.format(
        amount=f"${rng.choice([5, 10, 25, 50, 100])},000",
        module=rng.choice(MODULES),
        team=rng.choice(TEAMS),
        err=rng.choice(ERRORS),
        rule=rng.choice(RULES),
        count=rng.choice([40, 120, 300, 1500]),
    )


def shift(priority: str, delta: int) -> str:
    i = max(0, min(len(PRIORITIES) - 1, PRIORITIES.index(priority) + delta))
    return PRIORITIES[i]


def make_ticket(i: int, rng: random.Random) -> dict:
    issue = rng.choice(ISSUES)
    impact_level = rng.choices(list(IMPACT_WEIGHTS), weights=list(IMPACT_WEIGHTS.values()))[0]
    subject = fill(rng.choice(issue["subjects"]), rng)
    body = fill(rng.choice(issue["bodies"]), rng) + " " + fill(rng.choice(IMPACTS[impact_level]), rng)

    priority = impact_level
    # Severe issue types get bumped up a level 40% of the time, trivial ones down.
    if issue["severity"] != 0 and rng.random() < 0.4:
        priority = shift(priority, issue["severity"])
    # Triage noise.
    if rng.random() < 0.08:
        priority = shift(priority, rng.choice([-1, 1]))

    return {
        "external_ref": f"SYN-{i:05d}",
        "subject": subject,
        "body": body,
        "category": issue["category"],
        "priority": priority,
        "resolution": fill(issue["resolution"], rng),
    }


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--n", type=int, default=1500, help="number of tickets")
    parser.add_argument("--seed", type=int, default=42)
    parser.add_argument("--out", type=Path, default=Path(__file__).parent / "tickets.csv")
    args = parser.parse_args()

    rng = random.Random(args.seed)
    rows = [make_ticket(i + 1, rng) for i in range(args.n)]
    args.out.parent.mkdir(parents=True, exist_ok=True)
    with args.out.open("w", newline="", encoding="utf-8") as f:
        writer = csv.DictWriter(f, fieldnames=list(rows[0]))
        writer.writeheader()
        writer.writerows(rows)

    counts = {p: sum(r["priority"] == p for r in rows) for p in PRIORITIES}
    print(f"wrote {len(rows)} tickets to {args.out}  priority counts: {counts}")


if __name__ == "__main__":
    main()

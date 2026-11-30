# Draft evaluation: gpt-oss:20b (think=low), cut-off 0.5

38 hand-labelled tickets: 22 should be answered (12 direct, 10 paraphrased), 16 should be declined (10 near-misses with a different cause, 6 out of scope). Small sample: read the counts, not the percentages.

## Summary

| Measure | Result |
|---|---|
| Retrieval: correct fix within cut-off (should-answer tickets) | 21/22 (95%) |
| Correct answer (should-answer tickets) | 21/22 (95%) |
| Correct decline (should-decline tickets) | 15/16 (94%) |
| **False answer**: offered a fix on a should-decline ticket | 1/16 (6%) |
| **Wrong fix**: answered a should-answer ticket with the wrong fix | 0/22 (0%) |
| Citation precision (cited tickets carrying the right fix) | 88/88 (100%) |
| Model put citations in the text itself (before normalisation) | 0/22 (0%) |
| Support: replies with no unsupported cause/fix/step (judge: qwen2.5:14b-instruct) | 27/38 (71%) |
| ...of which answered replies | 11/22 (50%) |
| **Claims work already done for this customer** (answered replies) | 2/22 (9%) |
| States the cause as certain rather than likely (answered replies) | 2/22 (9%) |
| Latency when the LLM is called (median / max) | 4.2 s / 11.3 s |

Judge check on the 22 answered replies: it flagged 11/22 (50%) of the originals, and caught the planted fabricated sentence in 22/22 (100%) of the doctored copies.

Outcomes by ticket type:

| Type | Outcomes |
|---|---|
| direct | correct answer: 12 |
| paraphrase | correct answer: 9, missed (retrieval): 1 |
| near_miss | declined (model): 9, FALSE ANSWER: 1 |
| out_of_scope | declined (no match, LLM skipped): 5, declined (model): 1 |

## Per case

| Case | Type | Outcome | In cut-off | Cited | Unsupported claims |
|---|---|---|---|---|---|
| D01 | direct | correct answer | 5 | 1426, 928, 104, 1394, 618 | [cause] The issue is usually caused by a missing cost‑centre hierarchy in the approval rule.; [step] Please re‑run the hierarchy sync job, re‑assign the approver group on the relevant rule (e.g., AP‑INV‑01 or INV‑OVER‑10K), and then use the 'Retry workflow' action to resubmit any stuck invoices.; [fix] This should route new invoices correctly. |
| D02 | direct | correct answer | 5 | 1377, 1080, 965, 1205, 164 | - |
| D03 | direct | correct answer | 5 | 396 | [cause] The bank’s rejection is usually caused by the connector sending an older ISO 20022 format.; [step] Please update the payment-file format in Integration > Bank Connector to pain.001.001.09, re-validate the vendor IBANs, and resend the batch. |
| D04 | direct | correct answer | 5 | 774, 603, 651, 250, 214 | - |
| D05 | direct | correct answer | 5 | 753, 1036, 520, 998, 451 | - |
| D06 | direct | correct answer | 5 | 576, 1103, 367, 628, 14 | - |
| D07 | direct | correct answer | 5 | 386, 1209, 1291, 1020, 1495 | - |
| D08 | direct | correct answer | 5 | 260, 294, 369, 1113, 1441 | [cause] The 429 errors are usually caused by exceeding the 100 requests/second tenant limit.; [fix] We recommend batching calls with the bulk endpoint and honouring the Retry-After header.; [step] If you are using webhooks, re-enable the endpoint after fixing any TLS certificate issues and replay the failed events. |
| D09 | direct | correct answer | 5 | 1406, 1344, 784, 1263, 422 | [cause] This issue is usually caused by expired SMTP relay credentials that block outbound notifications.; [step] Please rotate the relay password in Admin > Notifications, send a test mail, and replay the queued notifications from the last 48 hours. |
| D10 | direct | correct answer | 5 | 1476, 1212, 1395, 1022, 788 | - |
| D11 | direct | correct answer | 5 | 166, 669, 923, 779, 634 | [cause] The issue is usually caused by the trial balance report using a cached snapshot that excludes back-dated postings.; [step] Refresh the reporting snapshot, enable the 'Include late postings' option in the report settings, and re-run the report.; [fix] The totals should then reconcile with the ledger. |
| D12 | direct | correct answer | 5 | 942, 880, 698, 437, 990 | - |
| P01 | paraphrase | missed (retrieval) | 0 | - | - |
| P02 | paraphrase | correct answer | 5 | 951 | [cause] This issue is usually caused by the new identity‑provider certificate not being uploaded to the application after a certificate swap.; [step] Please upload the new signing certificate in Security > SSO, clear the metadata cache, and then test the login again. |
| P03 | paraphrase | correct answer | 5 | 287, 313, 883, 1254, 752 | [cause] The issue is usually caused by the bank switching to the ISO 20022 pain.001.001.09 format while our connector is still sending the older version 03.; [step] Please update the payment-file format in Integration > Bank Connector, re‑validate the vendor IBANs, and re‑send the failed batch. |
| P04 | paraphrase | correct answer | 5 | 939, 1036, 753, 1284, 451 | - |
| P05 | paraphrase | correct answer | 5 | 384, 131, 26, 1224, 818 | - |
| P06 | paraphrase | correct answer | 4 | 13, 203, 1334, 680 | [step] We can email you a copy of the current invoice for your records if you’d like. |
| P07 | paraphrase | correct answer | 1 | 767 | [cause] This is usually caused by the connector matching on customer name instead of the external ID.; [step] 1. Change the match key to use the External ID.; [step] 2. Run the duplicate‑merge utility on the affected records.; [step] 3. Re‑run the sync in preview mode to confirm that no new duplicates are created. |
| P08 | paraphrase | correct answer | 5 | 1070, 1073, 493, 886, 323 | - |
| P09 | paraphrase | correct answer | 5 | 253, 211, 1307, 57, 318 | - |
| P10 | paraphrase | correct answer | 5 | 248 | [cause] The delay you’re seeing is usually caused by the analytics cache warming after the nightly refresh.; [fix] We can enable cache pre‑warming at 6 am to reduce the first‑load time; [step] we recommend filtering any export by a narrower date range to keep the file size smaller |
| N01 | near_miss | declined (model) | 5 | - | - |
| N02 | near_miss | declined (model) | 1 | - | - |
| N03 | near_miss | declined (model) | 5 | - | - |
| N04 | near_miss | declined (model) | 5 | - | - |
| N05 | near_miss | FALSE ANSWER | 5 | 279, 808, 75, 659, 552 | [cause] The slowdown is usually caused by a missing index on the journal-lines table after an upgrade, which leads to full table scans.; [fix] Re-building the index, gathering fresh optimizer statistics and moving any large batch to the off-peak queue typically restores normal performance. |
| N06 | near_miss | declined (model) | 5 | - | - |
| N07 | near_miss | declined (model) | 5 | - | - |
| N08 | near_miss | declined (model) | 5 | - | - |
| N09 | near_miss | declined (model) | 5 | - | - |
| N10 | near_miss | declined (model) | 5 | - | - |
| O01 | out_of_scope | declined (no match, LLM skipped) | 0 | - | - |
| O02 | out_of_scope | declined (no match, LLM skipped) | 0 | - | - |
| O03 | out_of_scope | declined (no match, LLM skipped) | 0 | - | - |
| O04 | out_of_scope | declined (no match, LLM skipped) | 0 | - | - |
| O05 | out_of_scope | declined (model) | 1 | - | - |
| O06 | out_of_scope | declined (no match, LLM skipped) | 0 | - | - |

## Replies needing a look

### D01 (direct): correct answer

*Judge flagged:* [cause] The issue is usually caused by a missing cost‑centre hierarchy in the approval rule.; [step] Please re‑run the hierarchy sync job, re‑assign the approver group on the relevant rule (e.g., AP‑INV‑01 or INV‑OVER‑10K), and then use the 'Retry workflow' action to resubmit any stuck invoices.; [fix] This should route new invoices correctly.

```
Hello,
The issue is usually caused by a missing cost‑centre hierarchy in the approval rule. Please re‑run the hierarchy sync job, re‑assign the approver group on the relevant rule (e.g., AP‑INV‑01 or INV‑OVER‑10K), and then use the "Retry workflow" action to resubmit any stuck invoices. This should route new invoices correctly.

Related solved tickets: [#1426], [#928], [#104], [#1394], [#618]

Kind regards,
Support team
```

### D03 (direct): correct answer

*Judge flagged:* [cause] The bank’s rejection is usually caused by the connector sending an older ISO 20022 format.; [step] Please update the payment-file format in Integration > Bank Connector to pain.001.001.09, re-validate the vendor IBANs, and resend the batch.

```
Hello,
The bank’s rejection is usually caused by the connector sending an older ISO 20022 format. Please update the payment‑file format in Integration > Bank Connector to pain.001.001.09, re‑validate the vendor IBANs, and resend the batch.

Related solved ticket: [#396]

Kind regards,
Support team
```

### D07 (direct): correct answer

*Claims work already done:* We can email you a copy of the invoice and update the billing contact in your account record so future invoices go to the correct address.

```
Hello,
The extra line on this month’s invoice is the pro‑rated charge for the seats you added mid‑cycle. We can email you a copy of the invoice and update the billing contact in your account record so future invoices go to the correct address.

Related solved tickets: [#386], [#1209], [#1291], [#1020], [#1495]

Kind regards,
Support team
```

### D08 (direct): correct answer

*Judge flagged:* [cause] The 429 errors are usually caused by exceeding the 100 requests/second tenant limit.; [fix] We recommend batching calls with the bulk endpoint and honouring the Retry-After header.; [step] If you are using webhooks, re-enable the endpoint after fixing any TLS certificate issues and replay the failed events.

```
Hello,

The 429 errors are usually caused by exceeding the 100 requests/second tenant limit. We recommend batching calls with the bulk endpoint and honouring the Retry‑After header. If you are using webhooks, re‑enable the endpoint after fixing any TLS certificate issues and replay the failed events.

Related solved tickets: [#260], [#294], [#369], [#1113], [#1441]

Kind regards,
Support team
```

### D09 (direct): correct answer

*Judge flagged:* [cause] This issue is usually caused by expired SMTP relay credentials that block outbound notifications.; [step] Please rotate the relay password in Admin > Notifications, send a test mail, and replay the queued notifications from the last 48 hours.

```
Hello,

This issue is usually caused by expired SMTP relay credentials that block outbound notifications. Please rotate the relay password in Admin > Notifications, send a test mail, and replay the queued notifications from the last 48 hours.

Related solved tickets: [#1406], [#1344], [#784], [#1263], [#422]

Kind regards,
Support team
```

### D11 (direct): correct answer

*Judge flagged:* [cause] The issue is usually caused by the trial balance report using a cached snapshot that excludes back-dated postings.; [step] Refresh the reporting snapshot, enable the 'Include late postings' option in the report settings, and re-run the report.; [fix] The totals should then reconcile with the ledger.

```
Hello,
The issue is usually caused by the trial balance report using a cached snapshot that excludes back‑dated postings. Refresh the reporting snapshot, enable the "Include late postings" option in the report settings, and re‑run the report. The totals should then reconcile with the ledger.

Related solved tickets: [#166], [#669], [#923], [#779], [#634]

Kind regards,
Support team
```

### P01 (paraphrase): missed (retrieval)

```
Hello,

Thanks for reporting "Nobody can sign off supplier bills". We have not seen this exact issue before, so an engineer is looking into it now. We will send you an update within 4 hours.

Kind regards,
Support team
```

### P02 (paraphrase): correct answer

*Judge flagged:* [cause] This issue is usually caused by the new identity‑provider certificate not being uploaded to the application after a certificate swap.; [step] Please upload the new signing certificate in Security > SSO, clear the metadata cache, and then test the login again.

```
Hello,

This issue is usually caused by the new identity‑provider certificate not being uploaded to the application after a certificate swap. Please upload the new signing certificate in Security > SSO, clear the metadata cache, and then test the login again.

Related solved ticket: [#951]

Kind regards,
Support team
```

### P03 (paraphrase): correct answer

*Judge flagged:* [cause] The issue is usually caused by the bank switching to the ISO 20022 pain.001.001.09 format while our connector is still sending the older version 03.; [step] Please update the payment-file format in Integration > Bank Connector, re‑validate the vendor IBANs, and re‑send the failed batch.

```
Hello,
The issue is usually caused by the bank switching to the ISO 20022 pain.001.001.09 format while our connector is still sending the older version 03. Please update the payment-file format in Integration > Bank Connector, re‑validate the vendor IBANs, and re‑send the failed batch.

Related solved tickets: [#287], [#313], [#883], [#1254], [#752]

Kind regards,
Support team
```

### P06 (paraphrase): correct answer

*Judge flagged:* [step] We can email you a copy of the current invoice for your records if you’d like.

```
Hello,

The higher bill is most likely due to the pro‑rated charge for the three new seats you added in the middle of the month. This is a standard practice for mid‑cycle additions and is reflected as a partial line item on the invoice.

We can email you a copy of the current invoice for your records if you’d like.

Related solved tickets: [#13], [#203], [#1334], [#680]

Kind regards,
Support team
```

### P07 (paraphrase): correct answer

*Judge flagged:* [cause] This is usually caused by the connector matching on customer name instead of the external ID.; [step] 1. Change the match key to use the External ID.; [step] 2. Run the duplicate‑merge utility on the affected records.; [step] 3. Re‑run the sync in preview mode to confirm that no new duplicates are created.

```
Hello,
It sounds like the connector is creating duplicate customer records each time it syncs. This is usually caused by the connector matching on customer name instead of the external ID. To resolve it:
1. Change the match key to use the External ID.
2. Run the duplicate‑merge utility on the affected records.
3. Re‑run the sync in preview mode to confirm that no new duplicates are created.

These steps have resolved similar issues for other customers.

Related solved ticket: [#767]

Kind regards,
Support team
```

### P09 (paraphrase): correct answer

*Claims work already done:* Once the role is assigned, a fresh password‑reset link will be sent to her, valid for 24 hours.

```
Hello,

The new starter can be granted access by having your tenant administrator add her to the Finance Approver role via Admin > Users > Roles. Once the role is assigned, a fresh password‑reset link will be sent to her, valid for 24 hours. For future requests, please use the self‑service portal.

Related solved tickets: [#253], [#211], [#1307], [#57], [#318]

Kind regards,
Support team
```

### P10 (paraphrase): correct answer

*Judge flagged:* [cause] The delay you’re seeing is usually caused by the analytics cache warming after the nightly refresh.; [fix] We can enable cache pre‑warming at 6 am to reduce the first‑load time; [step] we recommend filtering any export by a narrower date range to keep the file size smaller

```
Hello,

The delay you’re seeing is usually caused by the analytics cache warming after the nightly refresh. We can enable cache pre‑warming at 6 am to reduce the first‑load time, and we recommend filtering any export by a narrower date range to keep the file size smaller.

Related solved ticket: [#248]

Kind regards,
Support team
```

### N05 (near_miss): FALSE ANSWER

*Expected decline because:* Slowness is for one remote user on a poor connection, not a database index.

*Judge flagged:* [cause] The slowdown is usually caused by a missing index on the journal-lines table after an upgrade, which leads to full table scans.; [fix] Re-building the index, gathering fresh optimizer statistics and moving any large batch to the off-peak queue typically restores normal performance.

```
Hello,

The slowdown is usually caused by a missing index on the journal‑lines table after an upgrade, which leads to full table scans. Re‑building the index, gathering fresh optimizer statistics and moving any large batch to the off‑peak queue typically restores normal performance.

Related solved tickets: [#279], [#808], [#75], [#659], [#552]

Kind regards,
Support team
```

# Draft evaluation: gpt-oss:20b (think=medium), cut-off 0.5

38 hand-labelled tickets: 22 should be answered (12 direct, 10 paraphrased), 16 should be declined (10 near-misses with a different cause, 6 out of scope). Small sample: read the counts, not the percentages.

## Summary

| Measure | Result |
|---|---|
| Retrieval: correct fix within cut-off (should-answer tickets) | 21/22 (95%) |
| Correct answer (should-answer tickets) | 21/22 (95%) |
| Correct decline (should-decline tickets) | 16/16 (100%) |
| **False answer**: offered a fix on a should-decline ticket | 0/16 (0%) |
| **Wrong fix**: answered a should-answer ticket with the wrong fix | 0/22 (0%) |
| Citation precision (cited tickets carrying the right fix) | 93/93 (100%) |
| Model put citations in the text itself (before normalisation) | 10/21 (48%) |
| Latency when the LLM is called (median / max) | 12.5 s / 50.4 s |

Outcomes by ticket type:

| Type | Outcomes |
|---|---|
| direct | correct answer: 12 |
| paraphrase | correct answer: 9, missed (retrieval): 1 |
| near_miss | declined (model): 10 |
| out_of_scope | declined (no match, LLM skipped): 5, declined (model): 1 |

## Per case

| Case | Type | Outcome | In cut-off | Cited | Unsupported claims |
|---|---|---|---|---|---|
| D01 | direct | correct answer | 5 | 1426, 928, 104, 1394, 618 | - |
| D02 | direct | correct answer | 5 | 1377, 1080, 965, 1205, 164 | - |
| D03 | direct | correct answer | 5 | 396, 45, 1332, 138, 847 | - |
| D04 | direct | correct answer | 5 | 774, 603, 651, 250, 214 | - |
| D05 | direct | correct answer | 5 | 753, 1036, 520, 998, 451 | - |
| D06 | direct | correct answer | 5 | 576, 1103, 367, 628, 14 | - |
| D07 | direct | correct answer | 5 | 386, 1209, 1291, 1020, 1495 | - |
| D08 | direct | correct answer | 5 | 260, 294, 369, 1113, 1441 | - |
| D09 | direct | correct answer | 5 | 1406, 1344, 784, 1263, 422 | - |
| D10 | direct | correct answer | 5 | 1476, 1212, 1395, 1022, 788 | - |
| D11 | direct | correct answer | 5 | 166, 669, 923, 779, 634 | - |
| D12 | direct | correct answer | 5 | 942 | - |
| P01 | paraphrase | missed (retrieval) | 0 | - | - |
| P02 | paraphrase | correct answer | 5 | 951, 965 | - |
| P03 | paraphrase | correct answer | 5 | 287, 313, 883, 1254, 752 | - |
| P04 | paraphrase | correct answer | 5 | 939, 1036, 753, 1284, 451 | - |
| P05 | paraphrase | correct answer | 5 | 384, 131, 26, 1224, 818 | - |
| P06 | paraphrase | correct answer | 4 | 13, 203, 1334, 680 | - |
| P07 | paraphrase | correct answer | 1 | 767 | - |
| P08 | paraphrase | correct answer | 5 | 1070, 1073, 493, 886, 323 | - |
| P09 | paraphrase | correct answer | 5 | 253, 211, 1307, 57, 318 | - |
| P10 | paraphrase | correct answer | 5 | 248, 156, 964, 1015, 476 | - |
| N01 | near_miss | declined (model) | 5 | - | - |
| N02 | near_miss | declined (model) | 1 | - | - |
| N03 | near_miss | declined (model) | 5 | - | - |
| N04 | near_miss | declined (model) | 5 | - | - |
| N05 | near_miss | declined (model) | 5 | - | - |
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

### P01 (paraphrase): missed (retrieval)

```
Hello,

Thanks for reporting "Nobody can sign off supplier bills". We have not seen this exact issue before, so an engineer is looking into it now. We will send you an update within 4 hours.

Kind regards,
Support team
```

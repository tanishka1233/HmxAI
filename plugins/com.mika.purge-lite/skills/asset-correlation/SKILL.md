---
name: asset-correlation
display: Lead related ledger
description: Organize the collected public clues into a relationship table: corresponding relationships, timelines, and conflicting records between the same domain name/company/product/person. No requests are made, only organization and judgment are made.
---

# Lead related ledger

After investigating more than a dozen clues, the real difficulty is not to continue searching, but to know which one is the same thing as which one.
This process only involves sorting: connecting entries in the ledger, marking the strength of the evidence, and pointing out contradictions.

## entrance

- There are already more than ten entries in the ledger, and users ask "What is the relationship between these" and "What is the overall situation?"
- The same entity has multiple names, multiple domain names, and multiple product lines, which look alike but are not.
- The two sources conflict with each other, and it is necessary to determine which one is more credible.

## steps

1. **Extract entities first**: Extract the companies, products, domain names, people, and time points that appear in the ledger, and create a row for each.
2. **Only connect lines with evidence**: The basis for connection must come from a record (with a link) in the ledger. Those connected by "names and images" are marked as **speculation** and do not incorporate facts.
3. **Mark Timeline**: Events of the same entity are arranged according to time; if the time is unknown, write "unknown time" and do not place it in the middle to fill up the number.
4. **Conflict marked**: The two sources say different things. Keep both. Write down their respective sources and differences. Do not reconcile them.
5. **分级**：`已证实`（两个独立来源）/ `单一来源` / `推测`（有间接证据）/ `存疑`（有反证）。
6. **Closed into a table**: one row for entities, one row for relationships, and each relationship is followed by a source. Use `ledger` to add new concluding entries.

## What's easy to make mistakes

- **Treat co-occurrence as cause and effect**: Two domain names hanging on the same IP can only mean "the same server", not "the same company".
- **Fill the gaps with speculation**: If there is a missing link in the chain, write it down. Don’t just fill in the “should be”.
- **Ignore time**: The same entity has changed its name and changed its subject, and records from different periods cannot be merged into one.
- **Excessive merging**: If the names are similar, they will be merged into one, which will make the entire table fundamentally wrong.
- **Leave only the conclusion without leaving counter-evidence**: Counter-evidence is often more informative than positive evidence.

## How to do it

- Every relationship can be traced back to the source along the ledger.
- Speculations and facts can be separated from the inside and outside, and you can see at a glance which ones need to be supplemented.
- Contradictions are not smoothed over, but written out.
- After reading it, users can tell "which items are most worth checking."

## When to stop and hand it over to the user

- There are only speculations at key nodes, and continuing to connect is just making up stories.
- Internal information is needed to judge (equity, contracts, personnel) - public channels cannot reach here.
- What users want is "how to use this relationship" rather than "what is this relationship" - beyond the scope of sorting, just say it.
- When it comes to personally identifiable information, it can only stop at public positions and public identities.

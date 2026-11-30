---
name: passive-recon
display: Public information retrieval
description: Only use public data sources for investigation: official sites, public announcements, Certificate Transparency logs, encyclopedias, news, and public databases. No detection request is sent to the target host during the entire process, and each clue must leave a clickable source link.
---

# Public information retrieval

This is a look-only investigation process: no scanning, no blasting, no login attempts, and no construction of any attack requests.
It has only one thing to do - to turn the information scattered in the public place into a ledger that others can review.

## entrance

- Users ask you to check a company, a product, a person, and a domain name, and the information may be scattered in multiple public sources.
- Users asked "Does this statement have any source?" and "Help me verify this."
- You've gone through three or four searches in one survey and you're starting to lose track of which ones come from where.

## steps

1. **Determine questions first**: Write "what you want to find out" into three or five questions that can be answered. If you can't find out clearly, say it on the spot. Don't change the target while checking.
2. **Only open sources**, priority: official website and announcement → government/regulatory public information → certificate transparency log (crt.sh) → mainstream news → encyclopedia and public database → community discussion (only clues, no conclusions).
3. **Each clue will be recorded on the spot**: Use `ledger` to record one, and there must be a `source` link. Things without links, no matter how reasonable, are not allowed to be written.
4. **Cross-validation**: The same fact comes from at least two sources that **do not copy each other from the same draft**; if there is only one source, mark "single source".
5. **Closing**: Group the ledger according to questions and write "Confirmed/Single Source/Doubtful/Cannot be found". Also write down what cannot be found.
6. **Delivery**: ledger path + conclusion + source corresponding to each conclusion.

## What's easy to make mistakes

- **Treat the search abstract as the original text**: The abstract will miss the qualifier. Click in to read the original text and then record it.
- **Forget that this is "no packet delivery"**: Once you start scanning ports, trying to log in, and running directory dictionaries, you have already crossed the line. None of that is done here.
- **The source is a paraphrase**: Three websites repost the same article, which is still the same source.
- **Write "not found" as "does not exist"**: The former is the result of the investigation, and the latter is the conclusion. There is a big difference between the two.
- **The ledger is written as a short composition**: one line per line, facts + sources, that’s enough.

## How to do it

- Each entry in the ledger has a source that can be clicked; `ledger` does not accept entries without links.
- The conclusions are divided into four categories: "Confirmed/Single Source/Doubtful/Unavailable", and no inferences are mixed into confirmations.
- Users can review it themselves along the ledger.
- No detection request was sent to the target host during the entire process.

## When to stop and hand it over to the user

- The things being checked involve personal privacy (address, phone number, ID card, family members) - only public identities and public positions will be done, stop here.
- What users want is "can it go in" and "are there any loopholes" - that is the second level of ability, which requires written authorization and directly states that it cannot be done.
- The sources conflict with each other and cannot be disproven.
- A paid database or internal profile is required to continue.

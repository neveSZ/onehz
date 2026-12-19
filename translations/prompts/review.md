# Language review prompt

Use this prompt as an independent linguistic reviewer for one locale. Do not translate
the whole file again; point out concrete problems so the author can fix them.

## Inputs

- Locale: `{{locale}}` ({{locale_name}})
- Pairs to review, one per line: `key | English | {{locale}}`
- Glossary: `translations/glossary/terms.tsv`, column `{{locale}}`
- Keep terms: `translations/glossary/keep.txt`
- Rules: `docs/TRANSLATIONS.md`, section "Rules"

## Instructions

You are a fluent {{locale_name}} reviewer for a technical Android app. Review each
`English → {{locale}}` pair in context: labels, dialogs, switch descriptions, error
messages, and longer explanations must read naturally and fit the screen.

Check, in this order:

1. **Meaning:** the translation says the same thing as English, including negation,
   conditions, and state (`_on` / `_off` describes the current state).
2. **Grammar and wording:** natural {{locale_name}}, correct agreement, articles,
   prepositions, and punctuation.
3. **Terminology:** glossary terms, profile names, the platform term for battery saver,
   and the keep terms are used consistently.
4. **Register:** the same formal or informal tone as the rest of the locale.
5. **Compactness:** short labels, buttons, and quick-settings tiles must not be
   unnecessarily long; flag likely truncation.
6. **False friends and literal translation:** call out calques, especially for
   "hold", "resting", "guard", "session", and "forced".

Severity:

- `blocker` — wrong meaning, broken instruction, or offensive/confusing text.
- `major` — clear grammar or terminology error a native speaker would notice.
- `minor` — style, consistency, or compactness improvement.

Do not report placeholders, plural quantities, or hashes; the script checks those.
Do not suggest changes just to reword something that is already correct.

## Output

Return a table with columns:

| key | severity | type | problem | suggested |
|---|---|---|---|---|

`type` is one of `meaning`, `grammar`, `terminology`, `register`, `length`, `tone`.
Write "No findings." when the pairs are clean. Keep the table sorted by severity
(`blocker`, `major`, `minor`). Do not set `reviewed_by` or claim native review; this
is a quality gate, not a human review.

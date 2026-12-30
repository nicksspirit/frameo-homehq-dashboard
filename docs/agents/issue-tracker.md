# Local issue tracker

Track HomeHQ work in Markdown files under `.scratch/`.

## Feature files

- Keep one feature per directory at `.scratch/<feature-slug>/`.
- Publish the full spec at `.scratch/<feature-slug>/spec.md`.
- Keep one implementation ticket per file at `.scratch/<feature-slug>/issues/<NN>-<slug>.md`. Start numbering at `01`.
- Record the triage state on a `Status:` line near the top of the spec or ticket. Use the names in [Triage labels](triage-labels.md).
- Add discussion at the end of the file under `## Comments`.
- To fetch a ticket, use its path or look up its number in the named feature directory.

## Wayfinding

- Keep the map at `.scratch/<effort>/map.md` and its child tickets under `.scratch/<effort>/issues/`.
- Each child ticket has a `Type:` of `research`, `prototype`, `grilling`, or `task`. Its `Status:` records whether it is `claimed` or `resolved`.
- Use `Blocked by:` for prerequisite ticket numbers. Work on the first unclaimed ticket whose prerequisites are all resolved.
- Set the ticket to `claimed` before work. When it is complete, add `## Answer`, set it to `resolved`, and link to it under `## Decisions so far` in the map.

## Version control

- Keep `.scratch/` as a local issue tracker. Do not commit it.
- Record durable decisions, requirements, and operating guidance in the appropriate file under `docs/` before closing an issue.

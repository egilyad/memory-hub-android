# Obsidian export — first phase

## Baseline
Keep the working capture application unchanged on `backup/stable-2027-01-02`.
Development takes place on `dev/obsidian-memory`. Git branches do not back up
private data on the phone. Export the existing history separately before testing.

## Goal
Export a local Obsidian vault as Markdown files, without changing or deleting
`captured_messages.jsonl`. No cloud upload or API keys in this phase.

## First iteration
1. Read the existing JSONL through the current library grouping logic.
2. Export one Markdown note per logical message, using the latest revision.
3. Include role, timestamp and stable message key as metadata.
4. Use deterministic, filesystem-safe filenames derived from the message key.
5. Create an index note with Obsidian wikilinks to each exported note.
6. Offer a user-initiated ZIP export via Android's document picker; keep the
   existing single Markdown export intact.
7. Report export success or failure explicitly. Never overwrite source records.

## Limitations
The capture does not yet have reliable conversation IDs. Do not invent chat
boundaries or semantic relationships. The index links provide a basic graph,
not automatic knowledge extraction. Unknown roles remain unknown. Revisions
are not separate notes in the first iteration.

## Validation
- Repeated exports produce the same note names for the same message keys.
- Duplicate revisions do not create duplicate notes.
- Unicode, Markdown and multiline text survive export.
- Empty history and invalid records are handled without data loss.
- Export works offline and does not change capture or accessibility settings.
- Test on the phone with a copy of the history before replacing any installed app.

## Later
Conversation grouping, topic extraction, backlinks based on actual relationships,
and optional synchronization with the separate cloud AI Memory Center.

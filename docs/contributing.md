# Contributing and repo conventions

Thanks for helping. By contributing you agree your work is released into the
public domain under the [Unlicense](../LICENSE).

## Ground rules

1. **No personal information.** No names, emails, device identifiers, account
   IDs, locations, keys or tokens in code, docs, commits, screenshots or logs.
   Use placeholders such as `<your-api-key>`.
2. **Configuration over code.** Anything a forker might need to change goes in
   configuration ([configuration.md](configuration.md)), not in source.
3. **Permissive dependencies only.** Every dependency must be compatible with
   redistribution under the Unlicense (Apache-2.0, MIT, BSD and similar).
4. **Clean Architecture.** Follow the module rules in the [ARD](ard.md):
   `:domain` stays pure Kotlin; R1-specific code stays in `:hardware`.

## Documentation

- All maintained documentation lives in `docs/`. The README in the repo root is
  the only exception.
- File names are lowercase kebab-case: `docs/flashing.md`,
  `docs/adr/0006-short-title.md`.
- Tools and agents sometimes write documents into dot-directories (for example
  `.superpowers/`, `.claude/`). Those directories are git-ignored. If such a
  document needs to be kept, move it into `docs/`, rename it to the convention
  above and link it from [docs/README.md](README.md).
- Diagrams are [Mermaid](https://docs.github.com/en/get-started/writing-on-github/working-with-advanced-formatting/creating-diagrams)
  code blocks (` ```mermaid `) so GitHub renders them. No ASCII or box-drawing
  diagrams. Quote node labels that contain punctuation, and use `<br/>` for
  line breaks.
- Significant design decisions get an ADR ([adr/README.md](adr/README.md)).
- Changes that users would notice get a line in [changelog.md](changelog.md).

## Hidden directories

Every directory whose name starts with `.` is ignored by git, except `.github/`
(GitHub only reads workflows and templates from there). Do not force-add files
from ignored directories.

## Branches, commits and pull requests

- Branch from `main`; one topic per branch.
- Commit messages use [Conventional Commits](https://www.conventionalcommits.org/)
  (`feat:`, `fix:`, `docs:`, `chore:`, `refactor:`, `test:`).
- PRs describe what changed and why, link the relevant PRD/ADR item, and pass
  CI once it exists.
- Reviewers check every PR for personal data and secrets before merging.

## Code style (once code lands)

- Kotlin official code style, enforced by ktlint/detekt in CI.
- Unit tests for domain and ViewModel logic; fakes for every port.

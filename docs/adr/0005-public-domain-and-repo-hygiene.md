# ADR-0005: Public domain license and repo hygiene rules

- **Status:** Accepted
- **Date:** 2026-12-18

## Context

The project is public and meant to be forked by anyone with an R1. It must be
completely free to copy and reuse, and it must never leak the maintainers'
personal data or secrets.

## Decision

- License the repo under **the Unlicense** (public domain dedication).
- **No personal information** in the repo: no names, emails, device serials,
  IMEIs, account IDs, home locations or API keys. Examples use placeholders.
- **Everything user-specific is configuration** (see
  [configuration.md](../configuration.md)).
- **All maintained documentation lives in `docs/`.** Documents that tools
  create in other places (for example `.superpowers/`) are moved into `docs/`
  and renamed to the conventions in [contributing.md](../contributing.md).
- **Dot-directories are ignored by git**, except `.github/`, which GitHub needs
  for workflows and templates.

## Consequences

- Anyone can reuse any part of the project with no attribution or conditions.
- Contributors cannot add copyleft code, and dependencies must be
  permissively licensed.
- Reviewers check every PR for personal data and secrets.

## Alternatives considered

- **MIT / Apache-2.0:** permissive but require keeping a notice.
- **CC0:** also public domain, but intended for content rather than software.

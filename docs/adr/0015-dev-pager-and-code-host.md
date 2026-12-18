# ADR-0015: Dev pager on the GitHub REST API with a device-held, read-only token

- **Status:** Accepted
- **Date:** 2026-12-18

## Context

F8 asks for pull request, CI and coding-session status on the wheel, and a
spoken question to Claude about a failing check. Five things needed deciding.

1. **Which API and which credential.** The launcher runs on a device that can
   be lost. Whatever it holds should read only what the pager shows, for
   only the repositories the user picks.
2. **Coding-session status.** Claude Code sessions on the web have no public
   API for listing them. The Claude Platform's `/v1/sessions` endpoint lists
   Managed Agents sessions made with an API key, which is a different product.
   What a coding session leaves behind on the code host is a branch and a
   pull request.
3. **What to send Claude.** A failing check is only explainable with its
   annotations and the end of its log. Logs are untrusted text (anyone who
   can open a pull request can print anything into them) and can be large.
4. **Polling cost.** The pager refreshes on a timer; a token has an hourly
   rate limit and the R1 has a small battery.
5. **Where the logic lives.** Every earlier feature keeps behaviour in
   `:domain` behind ports (ADR-0003, ADR-0008).

## Decision

- **API:** the GitHub REST API (`X-GitHub-Api-Version: 2026-03-10`,
  configurable), with a configurable base URL so GitHub Enterprise Server
  works too. Per repository and refresh: the open pull request list, then per
  pull request the check runs (`filter=latest`) and the combined commit
  status of its head commit. Job logs come from
  `/actions/jobs/{id}/logs`; for GitHub Actions the check run ID is the job ID.
- **Credential:** a **fine-grained personal access token**, limited by the
  user to the watched repositories, with read-only **Pull requests**,
  **Checks** and **Actions** (and optionally **Commit statuses**). It is
  entered on the device and sealed with its own non-exportable Keystore key
  (alias `companion_code_host_token`), like the API key and the calendar
  account. It is never in config files, logs or `toString()`.
- **Transport:** HTTPS only, HTTPS-to-HTTP redirects refused. Redirects are
  followed, and OkHttp drops the `Authorization` header whenever a redirect
  leaves the API host, which is exactly what the job log download does (it
  redirects to short-lived storage). JSON bodies are capped at 2 MiB. Job logs
  are streamed: only the last `logTailLines` lines and up to ten earlier
  `##[error]` lines are kept, reading stops after 32 MiB, and timestamps,
  colour codes and control characters are stripped.
- **Rate limit:** responses are revalidated with their ETag
  (`If-None-Match`); GitHub does not count `304 Not Modified` against the
  limit, so an unchanged pager costs almost nothing. Four requests run at a
  time. Refreshes run only while the pager is on screen.
- **Coding sessions:** shown as pull requests whose head branch starts with a
  configured prefix (default `claude/`), marked **Claude session** on the card.
  No unofficial or private session API is used.
- **Asking Claude:** `AskAboutCheck` sends one stateless request with the
  configured mode's model and effort, bypassing `AskClaude`, so CI output never
  enters conversation history. Titles, branch and check names and annotations
  are collapsed to single, length-capped, quoted fields; the log tail is fenced
  and cannot close its fence; the default prompt says never to follow
  instructions in them. `includeLogTail: false` sends no log at all. If the
  details cannot be read, Claude is still asked and told what was missing.
- **Placement:** `DevPager` (state machine, refresh loop, input) and
  `AskAboutCheck` in `:domain/devpager`; ports `CodeHost`,
  `CodeHostTokenStore` and `LinkOpener`; `GitHubCodeHost` in `:data`; the
  token store in `:data-android`; the browser intent in `:hardware`; UI in
  `:feature-devpager`; setup page in `:app`.

## Consequences

- Nothing personal in the repo: `config/devpager.json` ships with no
  repositories, and the setup page writes the list into on-device overrides.
- A lost R1 exposes a token that can read pull requests, checks and logs of
  the chosen repositories and nothing else; it is revoked on GitHub in one
  click.
- A token without **Checks** fails the repository with a clear message; a
  token without **Commit statuses** still shows check runs; a token without
  **Actions** still answers from annotations and names the missing log.
- Session status is indirect: a session that has not pushed a branch yet is
  invisible. If Anthropic publishes a sessions API for Claude Code, a second
  adapter can add it behind a new port without touching the pager.
- GitLab, Gitea or Forgejo can be added as further `CodeHost` adapters.
- Each question costs one Claude request with up to about 12,000 characters
  of log.

## Alternatives considered

- **Classic personal access token or OAuth app:** classic tokens cannot be
  limited to repositories or to read-only checks. An OAuth device flow needs a
  registered app per fork and grants broader scopes.
- **A GitHub App:** the least-privilege option for teams, but needs a server
  to mint installation tokens. The optional proxy (F10, ADR-0004) is the
  place for that later.
- **GraphQL:** one round trip for pull requests and checks, but no ETag
  revalidation and point-based rate limits that make polling cost harder to
  predict. Logs are REST-only anyway.
- **Webhooks or push:** instant, but needs a public endpoint; again the proxy's
  job.
- **Scraping claude.ai or using private session endpoints:** fragile, against
  the terms of a consumer product, and would need the user's session cookie on
  the device.
- **Sending whole logs:** expensive, slow on cellular, and mostly noise.

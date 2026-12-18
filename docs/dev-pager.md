# Dev pager

Glance at your open pull requests and their CI checks on the R1, one card per
pull request, and hold PTT to ask Claude why a check is failing (F8).

Design and trade-offs: [ADR-0015](adr/0015-dev-pager-and-code-host.md).
Settings: [configuration.md](configuration.md#dev-pager).

## Set it up

1. On GitHub, create a **fine-grained personal access token**
   (**Settings › Developer settings › Personal access tokens › Fine-grained
   tokens**):
   - **Repository access:** only the repositories you want on the pager.
   - **Repository permissions**, all **Read-only**:

     | Permission | Needed for |
     |------------|------------|
     | Pull requests | The cards |
     | Checks | Check runs and their annotations |
     | Actions | The end of a failing job's log, for Claude |
     | Commit statuses | Optional: older CI that reports statuses |

     Metadata is added automatically. Give it a short expiry; you can make a
     new one at any time.
2. On the R1, tap **Dev** on the walkie-talkie screen, then **Set up** (or
   **⚙ Settings › Debug screen › Dev pager setup**).
3. Paste the token. Typing on the R1 is fiddly, so tap the field and send
   it from a computer without it landing in your shell history:

   ```sh
   read -rs TOKEN && adb shell input text "$TOKEN"; unset TOKEN
   ```

4. List the repositories, one `owner/name` per line, and tap **Save**.

The token is sealed with its own Android Keystore key and never leaves the
device except to GitHub. The repository list is kept in the on-device
settings, not in the repo. To use GitHub Enterprise Server, set `apiBaseUrl`
in `config/devpager.json`.

## Controls

| Input | Action |
|-------|--------|
| Wheel up / down | Previous / next pull request |
| Hold PTT, speak, release | Ask Claude about the card on screen |
| Tap PTT | Ask the default question ("Why is this failing, and how do I fix it?") |
| Wheel while an answer shows | Scroll the answer |
| Wheel press | Close the answer, or leave the pager |
| Tap the card | Open the pull request in the browser |
| ‹ › ↻ **Exit** | Move, refresh now, leave |

## What it shows

```mermaid
flowchart TB
    top["Dev · 2/7 · updated 3 min ago · ‹ › ↻ Exit"]
    errors["Problems per repository<br/>(token rejected, rate limited, offline)"]
    card["Card: ✕ app #42 · Claude session<br/>title, branch · author · age<br/>2 failing · 1 running · 5 passed<br/>failing checks first"]
    answer["Your question and Claude's answer<br/>(while asking)"]
    ask["Hold to ask Claude"]
    top --> errors --> card --> answer --> ask
```

- Cards are ordered failing first, then running, then passed, newest first
  within each. The card you are on stays in focus when the list refreshes.
- **Claude session** marks pull requests whose branch starts with a
  configured prefix (`claude/` by default), which is where Claude Code
  sessions push their work. There is no public API for Claude Code session
  status, so a session shows up once it has pushed a branch and opened a pull
  request.
- If a repository cannot be read, the pager says why and keeps its last
  cards on screen.

## How it works

```mermaid
sequenceDiagram
    participant User
    participant Pager as DevPager (:domain)
    participant Host as GitHubCodeHost (:data)
    participant GH as GitHub REST API
    participant Ask as AskAboutCheck
    participant LLM as LlmGateway
    loop every refreshMinutes while on screen
        Pager->>Host: openPullRequests(repo)
        Host->>GH: pulls, check-runs, status (If-None-Match)
        GH-->>Host: 200 or 304 Not Modified
        Host-->>Pager: pull requests with checks
    end
    User->>Pager: hold PTT, speak, release
    Pager->>Host: failureDetails(first failing check)
    Host->>GH: annotations, job log (redirect to storage, no token)
    GH-->>Host: annotations, last log lines
    Pager->>Ask: question, pull request, details
    Ask->>LLM: one stateless request
    LLM-->>Pager: streamed answer on screen
```

## Privacy

- The token is read-only, limited to the repositories you chose, sealed on
  the device and excluded from backups. Revoke it on GitHub if the R1 is lost.
- Nothing is fetched while the pager is off screen.
- When you ask, Claude receives the pull request title, branch, check names
  and summaries, annotations and up to `logTailLines` lines of the failing
  job's log. Set `ask.includeLogTail` to `false` to send no log. Questions and
  answers are not saved in conversation history.
- Logs and titles are treated as untrusted text: they are quoted or fenced,
  and Claude is told never to follow instructions inside them.

## Unverified on hardware

- Readability of the card and answer on the 2.88" screen.
- Speech accuracy for code words (branch and check names) with the small Vosk
  model; a tap asks the default question instead.

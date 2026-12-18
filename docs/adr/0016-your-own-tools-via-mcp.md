# ADR-0016: Your own tools through MCP, run from the device

- **Status:** Accepted
- **Date:** 2026-12-18
- **Resolves:** the open tools question in [ADR-0004](0004-direct-api-optional-proxy.md)

## Context

F10 lets Claude on the R1 use the person's own services, such as home
automation, through the Model Context Protocol (MCP). ADR-0004 assumed tools
would wait for a self-hosted proxy. Three facts change that:

- The Claude Messages API has an **MCP connector** (`mcp_servers` plus an
  `mcp_toolset`, beta `mcp-client-2025-11-20`). Anthropic's servers call the
  MCP server, so it must be reachable over public HTTPS, and there is no point
  where the device can ask before a tool runs. Its own docs suggest
  allowlisting only safe tools when a human should confirm state changes.
- Home servers (Home Assistant's `/api/mcp`, for example) usually live on the
  home network. The API cannot reach them, but the R1 can.
- MCP's Streamable HTTP transport is plain HTTPS POSTs, small enough to
  implement in the launcher. The current revision (2026-07-28) is stateless;
  servers on 2025-11-25 and earlier still need the `initialize` handshake.

People want devices and lights to be safe from a misheard sentence or a
prompt injected through a tool result, so actions must be confirmable.

## Decision

1. **Each server has a route.**
   - **This device** (default): the launcher is the MCP client. It lists the
     server's tools, offers them to Claude as client tools named
     `<server>__<tool>`, runs the calls Claude asks for, and sends the
     results back. Works on the local network.
   - **Claude API**: the server goes out as an MCP connector server. Only
     tools set to **Auto** are enabled, through `default_config` and per-tool
     `configs`, because nobody can be asked first.
2. **Every tool has a permission**, set per tool on the device: **Ask**
   (default: the device asks before each use), **Auto** (runs without asking,
   meant for read-only tools) or **Off** (Claude never sees it). Server
   annotations such as `readOnlyHint` are untrusted by default; a forker can
   let read-only, non-destructive tools skip the question with
   `trustReadOnlyHints`.
3. **Confirmation is a hardware gesture.** The walkie-talkie stops speaking,
   shows a card listing every argument (flattened to name and value, nothing
   ellipsized away) and reads the question with the first values aloud. PTT
   allows only once the question has been read and the card has been up for
   a moment, because PTT is also the interrupt gesture; the wheel skips at
   any time; silence declines `confirmTimeoutSeconds` after the question. Look has nobody to ask, so it declines
   every tool that needs approval; the dock brief and voice capture offer no
   tools.
4. **The loop lives in the domain** (`AskClaude`), bounded by
   `maxRoundsPerAnswer`. The gateway returns the assistant turn in the SDK's
   own JSON so thinking and tool blocks go back unchanged. Only the question
   and the final text are saved to history; tool calls and results are not.
5. **Secrets stay on the device.** Server addresses, tokens and permissions
   are entered on the device and sealed together with their own Keystore key
   (`companion_tool_servers`). `config/tools.json` holds only policy, and
   tools are off by default.
6. **The MCP client** speaks Streamable HTTP 2026-07-28 first (per-request
   `_meta`, `MCP-Protocol-Version`, `Mcp-Method`, `Mcp-Name`, mirrored
   `x-mcp-header` parameters) and falls back to the `initialize` handshake
   (2025-11-25) when a server answers without a modern MCP error, remembering
   the era per URL. HTTPS only, redirects never followed, bodies (including
   SSE lines) capped, and calls cancelled at the socket when the answer is
   abandoned. Listing waits at most a few seconds per server before a
   question, and a failed server is skipped for a minute. A saved token is
   only reused while the address keeps its scheme, host and port.
7. **No proxy is built.** stdio servers can be bridged by any off-the-shelf
   stdio-to-Streamable-HTTP gateway the person already trusts; the optional
   API proxy of ADR-0004 stays a setting.

```mermaid
flowchart LR
    U["PTT question"] --> A["AskClaude"]
    A -->|"client tools"| G["Claude API"]
    G -->|"tool_use"| A
    A -->|"Ask"| C{"Confirm on R1"}
    C -->|"PTT"| M["MCP client on R1"]
    C -->|"wheel or timeout"| D["Declined result"]
    A -->|"Auto"| M
    M -->|"HTTPS"| S["Your MCP server<br/>(home network)"]
    G -->|"MCP connector, Auto tools only"| R["Your public MCP server"]
```

## Consequences

- Home automation works without exposing the home server to the internet and
  without running anything new.
- State-changing tools are confirmable by default; a misheard request or an
  injected instruction cannot switch something on silently.
- The launcher now owns a small MCP client to keep current with the spec.
  Only tool listing and calling are supported: no resources, prompts,
  sampling or elicitation (tools that need input return an error).
- OAuth sign-in is not supported yet: servers need a bearer token or no auth.
  Servers that only accept OAuth (newer Home Assistant releases prefer it)
  cannot be added until that lands.
- Connector traffic, including tool definitions and results, is retained by
  Anthropic under its standard policy and is not eligible for zero data
  retention; the device route sends tool results to the API as part of the
  conversation in the same way.
- Unverified on hardware: Home Assistant's server with a long-lived token,
  confirmation UX on the 2.88-inch screen, latency of listing on each answer
  (lists are cached for `listCacheMinutes`).

## Alternatives considered

- **Self-hosted proxy (ADR-0004's plan):** one more service for every forker
  to run and secure, and it still needs a confirmation channel back to the
  device. Kept possible: the API base URL remains configurable.
- **MCP connector only:** no confirmations and no LAN servers; fine for
  read-only public tools, which is why it remains as a route.
- **Official MCP Kotlin SDK:** a large Ktor dependency tree for the two calls
  the launcher needs; a small client is easier to audit on a device that
  holds tokens.
- **Trusting server annotations by default:** the MCP spec says clients must
  treat them as untrusted unless the server is trusted, and a wrong hint would
  skip a confirmation.

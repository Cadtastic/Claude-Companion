# Your own tools

Claude on the R1 can use your own [MCP](https://modelcontextprotocol.io/)
servers (F10): turn on a light through home automation, look something up in
a work system, and so on. Nothing personal goes in the repo: you add servers
and tokens on the device, and they are stored encrypted there.

Design and trade-offs: [ADR-0016](adr/0016-your-own-tools-via-mcp.md).
Settings: [configuration.md](configuration.md#your-tools).

## How it works

Each server has a **route**:

| Route | Who calls the server | Server must be | Confirmations |
|-------|----------------------|----------------|---------------|
| **This device** (default) | The R1 itself | Reachable from the R1 over `https://`, for example on your home network | Yes, for tools set to Ask |
| **Claude API** | Anthropic's API, through its MCP connector | Reachable from the internet over `https://` | None possible, so only tools set to Auto are turned on |

Each tool has a **permission**:

| Permission | What happens |
|------------|--------------|
| **Ask** (default) | The R1 stops talking, shows the action with every argument, and reads it aloud. Once the question has been read, PTT (or **Allow**) runs it; a press while it is still being read is ignored, so an interrupting press never approves. The wheel (or **Skip**) declines at any time; no answer declines after 20 seconds. |
| **Auto** | Runs without asking. Use it for read-only tools. |
| **Off** | Claude never sees the tool. |

```mermaid
sequenceDiagram
    participant You
    participant R1 as R1 launcher
    participant API as Claude API
    participant S as Your MCP server
    You->>R1: Hold PTT: "Turn on the kitchen light"
    R1->>S: List tools (cached for a few minutes)
    R1->>API: Question plus your tools
    API-->>R1: Use home__light_on {"room": "kitchen"}
    R1->>You: "Allow Kitchen light on?"
    You->>R1: Press PTT
    R1->>S: Call light_on
    S-->>R1: Done
    R1->>API: Tool result
    API-->>R1: "The kitchen light is on."
    R1->>You: Spoken answer
```

## Add a server

1. Turn tools on: **⚙ Settings › Set up tools**, then the switch at the top.
2. **Add server**, then fill in:
   - **Short name**: lowercase, such as `home`. Claude sees tools as
     `home__<tool>`.
   - **MCP address**: the server's Streamable HTTP endpoint, `https://` only.
     Redirects are not followed, so use the final address.
   - **Token**: sent as `Authorization: Bearer`. Leave it empty for servers
     without auth. Long tokens are easier to type with
     `adb shell input text '<token>'` while the field is focused.
   - **Runs on**: **This device** or **Claude API** (see above).
3. **Load tools** lists what the server offers. Tap a tool's permission to
   cycle Ask, Auto and Off. **New and unlisted tools** sets the permission for
   tools the server adds later.
4. **Save**. The next question can use the tools.

The server list shows each server with a switch to pause it without deleting
it. Tap a server to change it; an empty token field keeps the saved token, but
only while the address still points to the same host and port. Change the host
and you type the token again, so it never goes to a server it was not meant for.

A server that does not answer within 4 seconds is left out of that answer, and
one that failed is skipped for a minute, so being away from home does not slow
every question down.

### Home Assistant

Home Assistant's Model Context Protocol Server integration serves tools at
`/api/mcp` on your Home Assistant address. Use **This device**, keep device
controls on **Ask**, and give it a token. Its newest releases prefer OAuth
sign-in, which Companion does not support yet; whether a long-lived access
token is accepted has not been tested on the device. Home Assistant must be
served over HTTPS (for example its SSL add-on or a reverse proxy).

### Servers that only run locally (stdio)

Companion only speaks HTTPS. Run a stdio server behind any stdio-to-Streamable
HTTP gateway you trust, on a machine the R1 can reach over HTTPS, and add the
gateway's address.

## Where tools work

- **Walkie-talkie**: everything above.
- **Look**: tools set to Auto can run; tools set to Ask are declined, since
  Look has no confirmation step.
- **Questions queued while offline** ([cellular.md](cellular.md)): answered
  later with Auto tools only; Ask tools are declined, since nobody is there
  to confirm.
- **Dock brief, voice capture and location reminders**: no tools.

## Privacy and safety

- Server addresses, tokens and permissions are sealed together with their own
  Android Keystore key (`companion_tool_servers`), kept out of backups, and
  never written to config files.
- Tokens go only to the server they belong to. With the **Claude API** route
  the token is sent to Anthropic, which uses it to call your server.
- Tool results are sent to Claude as part of the conversation. Claude is told
  never to follow instructions inside a result, and Ask tools still need
  your press. Traffic through the MCP connector, including tool results, is
  kept under Anthropic's standard retention and is not eligible for zero data
  retention.
- History keeps only your question and the final answer, not tool calls or
  results.
- Turning tools off (or pausing a server) stops all contact with it.

## Limits

- Only listing and calling tools is supported; MCP resources, prompts,
  sampling and elicitation are not. A tool that asks for more input returns
  an error to Claude.
- No OAuth sign-in yet.
- Images and audio returned by a tool are named (`[image]`) but not sent to
  Claude.

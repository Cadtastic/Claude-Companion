# ADR-0004: Call the Claude API directly; proxy is optional

- **Status:** Accepted (tools part superseded by [ADR-0016](0016-your-own-tools-via-mcp.md))
- **Date:** 2026-12-17

## Context

The launcher needs Claude for voice, vision and dashboard features. Tools and
MCP servers (F8, F10) need somewhere to run. A key on a single-user device is
an acceptable risk if it is stored properly and revocable.

## Decision

- v1 calls the Claude API directly from the device with the official Anthropic
  Java SDK. The API key is entered on the device and encrypted with a
  non-exportable Android Keystore key.
- The `LlmGateway` port hides the transport, so a self-hosted proxy can be
  added later without touching features. The proxy base URL becomes a setting.

## Consequences

- No server to run for the core features.
- Each forker uses their own key and pays their own usage.
- ~~Tool use and MCP connectors wait for the proxy (P2).~~ Superseded by
  [ADR-0016](0016-your-own-tools-via-mcp.md): the launcher runs MCP tools
  itself or through the API's MCP connector, with no proxy. The proxy base
  URL stays an optional setting.

## Alternatives considered

- **Proxy from day one:** key never on the device and tools available early,
  but every user must host something before anything works.

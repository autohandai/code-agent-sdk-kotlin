# Concurrent Session Awareness

CLI-3 publishes live session records to `~/.autohand/active-agents/*.json`. The Kotlin SDK observes these peers safely without mutating your global configuration.

## Configuring Awareness Tier

```kotlin
import ai.autohand.sdk.Agent
import ai.autohand.sdk.types.SessionAwarenessTier

Agent {
    cwd = "."
    sessionAwareness(SessionAwarenessTier.COORDINATE)
}.use { agent ->
    val peers = agent.getSessionPeers()
    for (peer in peers) {
        println("${peer.sessionId} (${peer.mode}) -> ${peer.activity?.phase}")
    }
}
```

## Streaming Peer Lifecycle Events

Subscribe to `agent.events()` (or `sdk.events()`) to receive:
- `AgentEvent.SessionPeerJoined`
- `AgentEvent.SessionPeerUpdated`
- `AgentEvent.SessionPeerLeft`
- `AgentEvent.SessionAwarenessError`

All peer `instruction` and `command` strings are sanitized against ANSI escape and terminal control characters at the filesystem trust boundary.

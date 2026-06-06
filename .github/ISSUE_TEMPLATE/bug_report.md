---
name: Bug report
about: Report something that does not work as documented
labels: bug
---

## What happened

<!-- One or two sentences. What did you expect, what did you get instead? -->

## Reproduction

<!-- Minimal steps: how the agent was attached and what you did in-game. The shorter the better. -->

## Target details

- Minecraft version: 
- Loader: vanilla / Fabric / Forge / NeoForge (with version if loader)
- How the agent was attached (full `-javaagent` + `-Dloontail.network.*` flags): 
- Network service URL (redact host if private): 
- devMode on/off: 

## Environment

- OS + version: 
- JDK / Java runtime version (`java -version`): 
- Agent jar version (from the jar name / manifest `Implementation-Version`): 

## Agent log

<!-- Paste the `[LoontailNetwork] …` lines. Run with `-Dloontail.network.debug=true` for stack traces.
     Tokens/secrets are never logged, so the full output is safe to share. -->

```
```

## Safe-mode?

<!-- Did the agent log a warning and drop to logging-only (NoopNetworkUi), or did a specific
     Capability/FeatureGroup degrade? If so, paste that line. -->

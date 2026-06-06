## Summary

<!-- What does this PR do, in 1-3 sentences. -->

## Changes

<!-- Bullet list of the substantive changes. -->
- 

## Why

<!-- The motivation. Link to the issue if there is one. -->

## Breaking changes

<!-- Delete this section if none. -->
<!-- Renamed/removed JVM properties or inline agent args, changed AgentLog module/event
     strings, changed a VersionProfile's supported range or stable MemberRef keys, or changed
     the agent jar's manifest/entry list. List each break here and call it out in the PR title
     (e.g. "feat!: ..."). -->

## Test plan

- [ ] `npm run typecheck` passes
- [ ] `npm run lint` passes
- [ ] `npm test` passes (launch-script unit tests)
- [ ] `npm run test:gradle` passes (JUnit 5 suite; requires JDK 21+)
- [ ] Version-support change: `npm run verify:versions` re-run and `config/minecraft-versions.json` committed
- [ ] Jar-contents change: `docs/build/jar-entries.golden.txt` regenerated (CI parity gate)
- [ ] New behaviour has a test (or note why it doesn't)

## Notes for reviewer

<!-- Anything you want the reviewer to look at first. Optional. -->

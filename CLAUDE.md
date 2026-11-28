# Loadout Lab — project instructions

A RuneLite plugin: best-in-slot sets from the gear the player OWNS, per enemy
and combat style, with exact DPS. Plan lives in `docs/ROADMAP.md`.

**Load the `runelite-dev` skill (user-level, `~/.claude/skills/runelite-dev/`)
before any RuneLite work in this repo** — it carries the verified threading
model, perf costs, hub rules, PluginMessage contracts, and release/ID
conventions this project is built on. Update the skill when new RuneLite facts
are learned here.

## Build & verify

```bash
./gradlew run        # dev client with the plugin (--developer-mode --debug -ea)
./gradlew preSubmit  # test + checkTokens (hub 200k cap) + checkGlyphs (ASCII UI strings)
```

The user runs builds themselves — stop at the branch/artifact and hand over
the `run` command.

## Non-negotiable constraints (inherited from goal-planner, all learned the hard way)

- **Threading:** game-state reads on the client thread; Swing on the EDT;
  EventBus handlers run on the POSTER's thread. Never do real work per-event —
  dirty flags drained once per tick (`ItemContainerChanged` is an event storm:
  one event per bank slot).
- **Persistence:** ConfigManager writes amplify (flushed + synced remotely).
  Save per-entity, gate aggregate writes on real dirtiness, scope stored data
  per RuneLite config profile.
- **Data:** big tables ship as resource TSV/JSON (exempt from the hub token
  cap) with regeneration scripts. Numeric game IDs come from the RuneLite
  `gameval` classes or the cache — NEVER from wiki text fetches.
- **Strings:** ASCII only in UI/chat/hub-description strings (macOS Tahoe
  tofu); `checkGlyphs` enforces.
- **Releases:** build against `latest.release`; dev-on-snapshot only for
  verifying new-content data, revert before committing to a shippable branch.
- **Perf:** the optimizer/caching design assumes: engine calls are pure and
  memoizable; the owned-collection has a fingerprint that changes only on real
  container changes; no network calls at query time.

## Conventions

- Test-first for anything other code calls (per user's global rules); real
  stores against in-memory fakes, Mockito for stateless collaborators.
- Feature changes update README + CHANGELOG in the same change.
- Player-facing text is written for players, not developers.
- License (D1 decided): the engine derives from guccifurs/best-dps
  (BSD-2-Clause) - keep its license text with the derived code. Do NOT copy
  code from weirdgloop/osrs-dps-calc (GPL-3.0) into this repo; its published
  formulas/behavior may inform reimplementation, and its data JSON is vendored
  as resources (wiki data, CC BY-NC-SA - keep the attribution notice).

## Account types: deliberately none, with one exception

The plugin has NO ironman/account-type detection, on purpose (2026-07-08,
the maintainer tests on an ironman). Every feature - upgrade budget, GE
prices, dream items, risk math - treats every account as a normal
account. The one exception (Andrew 2026-11-27): an Ultimate Ironman
(VarbitID.IRONMAN == 2) has costume room pieces counted only in whole
sets, because the game will not let a UIM take a piece out of a partial
set - a fact about what is usable, not a mode. It replaced a checkbox
only a UIM would ever tick. Do not add any other account-type gating, and do NOT build iron-specific
acquisition modes (e.g. "obtainable without the GE"): many upgrade items
are craftable or vendor-bought, so GE price is an acceptable acquisition
proxy for everyone, and quest rewards + dream items cover the rest.
Features an account cannot use are simply ignored by the player.

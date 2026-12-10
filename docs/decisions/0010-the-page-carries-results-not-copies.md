---
status: accepted
date: 2026-12-09
decision-makers: ajkatz
---

# The page carries the search's results, not string-keyed copies of them

## Context and Problem Statement

Loadout Lab lives under the Plugin Hub's 200,000-token limit for
automatic review, and since 0.8.0 every feature release has needed a
"slim" pass to stay under it. Slim 23 (2026-12-09) spent the last large
mechanical lever. For 0.11.0 Andrew asked for "a more permanent solution
to requiring slim passes. i feel as if there is an efficiency gain to
help us eliminate tokens".

A census of main source found one: the plugin still talks to itself
across the Companion seam of [ADR-0008](0008-mascot-companion-plugin.md).
That seam carried a page of JSON-safe maps to a renderer in another
plugin's classloader, and string commands back. [ADR-0009](0009-merge-back-single-plugin.md)
merged the renderer in, but kept the shape: `RenderModel` copies typed
results into maps key by key, the renderer reads them back key by key,
and every click is a string command with a map of arguments.

Measured on 0.10.1 (raw o200k tokens of main source, about 180,000 in
all): building the maps 4,792; reading them in the renderer 3,082;
sending and parsing commands about 1,080.

## Decision

Where a page node is a copy of an object the search already made, the
page carries that object and the renderer reads its fields. The copy,
its keys and the keyed reads go.

It is done in stages, one slice of the page at a time. A typed node sits
inside the page map beside the nodes not yet converted, so every stage
ships on its own and is measured on its own.

Rules a stage keeps:

1. **Value equality.** `CompanionLink.publishPage` skips a page equal to
   the last one (most silent refreshes land the same answer). Maps gave
   that for free; a typed node must compare by value (`@EqualsAndHashCode`).
2. **No parallel view classes.** The point is to delete the copy, so a
   node becomes the engine's or the search service's own class. A small
   class of its own is for values the page derives and nothing else holds.
3. **Fixtures stay JSON.** `pages.txt` keeps whole pages as JSON. The
   test serializer writes a typed node as its fields by name, and
   `render/Pages.revive` puts the object back when a fixture is read: one
   row there per typed node.
4. **The renderer may name result classes.** `com.ll.render` importing
   `com.ll.engine` and `com.ll.optimizer` result types is the intended
   end state, not a leak: there is one plugin.
5. **Dead payload is deleted, not ported.** A copied field no renderer
   reads is dropped with the copy.

The command side (string commands and argument maps) is a later decision,
taken when the page side has shown what it returns.

## Stage 1: damage taken (2026-12-09)

A card's `incoming` node is the search's `Incoming.Taken`.
`RenderModel.incoming` is gone, with a per-attack `threats` list that was
built on every card and read by nothing.

Main source by the gate's count: 199,826 to 199,559 (-267). The render
baseline (every fixture page's component tree and tooltips) is unchanged.

## Consequences

- Expected return, corrected the same day. Scaling this one slice up
  gave 4,000 to 5,000 of the bot's tokens for the page side, but the
  slice was pure copying and most of the model is not: reading the rest
  of `RenderModel` found about 750 more tokens of plain copies (stats,
  mode trade, kill time, item cells, the mob node, risk) beside the
  ladder, the gold border, the assume icons and the trip, which derive
  what they hold. With the renderer's keyed reads (about 3,000, of which
  a typed node returns a bit under half) the page side is nearer 2,000,
  and page parameters and commands perhaps another 500 to 1,000. Each
  stage's own measurement replaces this figure.
- New card features stop paying twice (once to copy a value in, once to
  read it out).
- The model golden's page text changes at each stage, since a typed node
  prints its own field names.
- `docs/COMPANION_CONTRACT.md` already reads as history; `CompanionLink`
  keeps its fossil name until the last stage.

## Considered and rejected

- **Typed view classes mirroring the maps.** Keeps the copy and adds
  declarations: the keyed reads shrink, the builder does not.
- **One big rewrite.** The card is 20,000 tokens of renderer over a page
  with a dozen kinds of node; a single change cannot be measured or
  shipped in parts.
- **Logic in a resource "language".** Resources do not count toward the
  limit, but moving behaviour into an interpreted file would dodge the
  review the limit exists to make possible. Plain tables stay welcome.
- **Asking for an exemption.** Not ours to decide; ADR-0009 records how
  the last discretionary ruling went.

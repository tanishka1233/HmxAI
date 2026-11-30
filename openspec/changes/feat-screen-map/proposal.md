# Screen map: Each App is a clickable page structure map, and APP.md is given to the model

## Why

MAX Now you can record the completed methods as "routes" and play them back step by step without adjusting the model at the beginning of the task (`core/learn/replay`). But the route is a **tiled linear path**: the "front and rear screen anchor points" of each step are calculated and thrown away, and there is no concept of a "screen" that survives across tasks. Consequences:

- Change a route that has not been completely traveled, even if most of the screens in the middle have been traveled, plan the entire route from scratch.
- When the playback landed on the wrong screen, it only reported "The N step does not match", but it could not tell "which screen it landed on now and how to proceed from this screen".
- The screen identity only has a thick fingerprint of "package name + up to 3 paragraphs of stable text", and there is no confidence in "whether this screen is the one I thought it was."

More fundamentally: many App **the page structure is fixed, only the content text** changes. This fixed structure (which pages are there, where to click) is something that the model must touch from scratch every time - it should be precipitated into a picture and given to the model along with `APP.md`.

In a word: ** is getting smarter (it knows where it is, can get from here to there, and can see the structural map of App), and its work is getting more and more stable (it will not overturn on a known path, and it can recognize and try again if it falls on the wrong screen). **

## What Changes

- Added **a clickable screen per App**: node = structure page (name + anchor point + level + transfer edge), edge = click navigation (click X on A screen → to B screen). The graph is grown by **Replay Run Record** self-learning, and can be reconstructed deterministically and holistically.
- Screen recognition (identity): Use "skeleton anchor point + coverage + rarity" sorting to replace the current rough matching of "take the first 3 stable text paragraphs"; if it is lower than the confidence level, say "don't know" and do not guess. **Only recognize the fixed skeleton, not the content text** (Every time the content changes, the skeleton remains unchanged).
- The screen image is injected into the model along with `APP.md`: `APP.md` is the text explanation, and the screen image is the page structure; the model enters App to get "Instructions + Maps", and after recognizing which screen you are on, you can also get "How to get there from this screen".
- Playback and connection: retry each step to recognize the screen and land on the wrong screen; if you don't hand it over, return "falling on the screen X + the way from this screen" instead of just saying "step N failed".
- Relative navigation: current screen → target screen Find the path in the picture, cut the common prefix, and segment the target that has not been completely traversed.

## Capabilities

### New Capabilities

- `screen-map`: Screen map - screen entity storage, deterministic reconstruction from running records, screen recognition (skeleton anchor point + rarity + confidence), transfer accounting, relative navigation, merge gate self-test.

### Modified Capabilities

- `replay`: The playback is changed from "Follow the fixed route" to "Follow the map" - identify the screen at each step, retry if you land on the wrong screen, and return "current screen + available path" if not correct.
- Knowledge injection (the step of injecting `APP.md` when entering App): Inject the screen image (page structure) together, which is complementary to `APP.md` (description).
- Running record `RunEvent.ActionTarget` The existing before/after anchor points continue to be used as raw materials for mapping (whether to expand the capture of more screen fingerprints, see design D4 D4.

## Impact

- core: Added `screenmap` modules (screen entities, images, screen recognition, reconstruction, navigation); `Replayer`/`RouteReplay` access screen recognition and screen drop verification; `RunLearning` replays the running record long image at the end; `RouteAnchors`'s stable skeleton text extraction is reused for screen recognition; the knowledge injection path adds screen segments.
- app: Screen image download (writable knowledge area `files/knowledge/apps/<x>/`, complementary to `APP.md` at the same level), atomic writing + revision verification.
- Behavior changes: There is an additional "long picture" step in the background learning after the task is completed; an additional "page structure map" is added to the context of entering App; the return copy when the playback does not match up has changed from "Failed at step N" to "Falled on the screen X, you can go from here".

Non-Goals See design for the anti-target.

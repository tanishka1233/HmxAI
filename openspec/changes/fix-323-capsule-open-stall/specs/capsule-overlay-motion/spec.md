## ADDED Requirements

### Requirement: The expansion animation reaches the final state within a limited time
The expansion animation of the floating layer of the suspended capsule (card expansion, side window appearance) SHALL reaches the final state within a limited time: the animation value reaches 1, and the expansion completion callback has been called. The frame clock is stalled (the suspension point of the waiting frame is never returned) MUST NOT Causes the unwind state to stay at an intermediate value or causes the unwind completion callback to never execute.

#### Scenario: The expansion is still in place when the frame stops
- **WHEN** The frame clock stalls during the floating layer expansion process (the suspension point of waiting frames will no longer be restored)
- **THEN** After exceeding the time limit converted by the animation duration and the system animation speed ratio, the animation value directly returns to 1, and the expansion completion callback is called exactly once

#### Scenario: Normal expansion is not affected
- **WHEN** The frame clock is normal and the system is not slowing down.
- **THEN** The expansion animation will finish naturally according to the original duration, and the animation value reaches 1. The expansion completion callback will be called as usual before the animation starts, without any intervention.

#### Scenario: There is enough time for system slow motion
- **WHEN** System animation speed multiplier is greater than 1 (slow motion)
- **THEN** The pocket time limit is converted according to magnification (the maximum magnification is calculated as 10 times at most), and the normal slow-motion expansion is not interrupted by the pocket

#### Scenario: Directly in position when closing animation
- **WHEN** The system turns off animation (reduce motion)
- **THEN** Expand without playing animation, get into position directly and call the expansion completion callback without taking the timeout path

### Requirement: The card geometry of the expanded final state is complete
The visible state SHALL after the card is expanded is consistent with the design geometry: the card takes full width according to the zoom level, is horizontally centered on the home screen, and has no edge cropping or stays at half-open zoom.

#### Scenario: The card is fully centered after expansion
- **WHEN** On the home screen in portrait mode and in the default zoom mode, click on the card of the floating capsule and wait for the expansion to complete.
- **THEN** The entire card area is within the screen, the left and right edges are generally symmetrical (centered), and the visible height is not less than the lower limit of the expected height of the gear.

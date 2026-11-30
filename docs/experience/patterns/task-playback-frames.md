# Task playback: from click to return, the intermediate details page must still be visible

Signal: The click on the list is followed by return, but the playback displays the list twice in a row; or the click circle appears on the page after the return. Selecting only one image by round will lose both the result screen and the source of the markers, and batch actions may also share rounds.

Processing: Associate the original image, the result image and the error according to the actual call number. If both are available, they will be displayed in order; the mark only belongs to the original image. Report evidence to locate result screenshots via observation and call numbers. The center of the element indicates position, and semantic scrolling can only indicate direction. Touch points are not inferred when old records only have screenshots. Uncollected and referenced files that have been lost are handled separately.

Verification scope: The original [PR #348](https://github.com/tanishka1233/HmxAI/pull/348) reproduced and verified the details page, red circle and sliding on a mobile phone. After splitting, `PlaybackTest`, `TaskReportViewModelTest` and `TaskPlaybackActionsTest` are used to check the event and screen association; unit testing cannot prove that the estimated position of a device element is the same as the real contact point.

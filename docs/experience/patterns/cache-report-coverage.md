# Denominator of cache hit rate

If the global Token can be matched, but the session hit rate of the mixed service provider is low, first check whether the model adapter still retains the reported status of the cache field. Some responses only provide input and output, others explicitly return zero cache reads. After converting the two to the same integer, the old running summary is indistinguishable.

The session panel accumulates hits Token on a per-request basis, and only counts in the denominator the request inputs that were explicitly reported to the cache. Three responses are mixed during inspection: hit, definite zero hit, and not reported. Unreported input should still increase session consumption. The old summary can supplement the lower limit of cumulative usage; if the coverage cannot be confirmed, it will remain unknown.

The return entries are `MeteredModelTest.conversationUsesReportedCacheDenominatorAndLatestMainContext` and `StreamingModelsTest.anthropicStreamTakesCumulativeUsageFromMessageDelta`. The former examines weighted and bypass calls for different input lengths, and the latter examines the streaming protocol's discrimination of zero hits and field misses. This conclusion applies to metered inference requests within a session.

Verify once: The single test of mixed reporting obtained 1,300 inputs Token, of which 400 were covered by the cache, 80 were hit, and the hit rate was 20%. The two rounds of script dialogue on the OnePlus phone also verified the refresh during operation and restart after completion; the real phone use case uses a fixed usage and is not connected to an online service provider.

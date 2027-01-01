# Device directory, local topology and journal

The device directory owns inventory, copying, and user-requested latency checks. Tap any remote device in the directory or the topology to inspect the **same** link sheet. Its “Device details and actions” button opens the existing upstream device controls.

The graph is this device’s point of view, not a map of remote-to-remote connections. A peer being online does not establish a path. The latest active status sample and a completed manual discovery ping are separate observations. The sheet timestamps the last ping; a reply older than 60 seconds is marked as such. Missing/unsupported traffic counters leave a gap in the 60-second graph. Neither opening the sheet nor opening the graph sends a ping. Traffic uses the existing foreground status sampler.

Events are kept only in memory, at most 150 per session. The first roster, newly seen/unknown peers, and gaps after returning to the app are baselines, not mass online/offline changes. A requested batch or six-ping series gets one replies/attempts summary on completion. Consecutive failures are not repeated. Device names are resolved from the currently visible MDM-filtered roster when displayed; endpoint addresses, packet contents, and hostnames are not written to history.

The core, transport, packet processing, package identity and signatures are out of scope. The only upstream response-model additions are optional Kotlin fields already returned by the pinned core for discovery pings. Run the standard JVM tests and Layoutlib screenshot suite documented in VISUAL_TESTING.md. Screenshots and tests use fictional peers; they do not exercise a live tunnel.

# fairplay-detector (W2), Week 1 spike

Not a service yet. Week 1 tries Kafka Streams with `TopologyTestDriver` on one windowed feature. Week 2 turns it into the detector (30-minute windows, all features, rule hits, `SuspicionRaised` on `fairplay.signals.v1`).

`SpeedFeature` reads `presence.pings.v1`. Event time is the gateway's `serverTs`. Per player and per tumbling window it keeps the highest speed implied by two consecutive positions (distance over time). A teleport shows as thousands of km/h.

What the spike showed:

- `TopologyTestDriver` runs the windowed aggregate with no broker, in about a second for the whole suite.
- Jackson 3 needs the `tools.jackson:jackson-bom` import: `kafka-streams` brings an older `jackson-annotations`.
- With tumbling windows, a jump between the last position of one window and the first of the next is missed (`aJumpAcrossAWindowBorderIsMissed`). Week 2 must use hopping windows, or keep the last position per player in a store outside the window.
- A late position (inside the grace period) counts but gives no speed.

```sh
cd fairplay && ./mvnw -B clean verify
```

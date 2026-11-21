package cityconquest.engine.hex;

import java.util.Map;

import cityconquest.engine.Team;

/** What a hex looks like after a tick. Equal snapshots are not published twice. */
public record HexSnapshot(String h3, String region, Team owner, long ownerVersion,
                          Map<Team, Integer> progress, Map<Team, Integer> presence, boolean contested) {}

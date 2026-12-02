# CityConquest: who did what, Week 3

As of Wednesday 2 December 2026, from each lane's pull request or branch.

| Person | Lane | Done so far | Where |
|---|---|---|---|
| Ionut (W1) | Ledger + infra | A capture whose contributor was sanctioned or held is refused or reverted, and the hex goes back to its previous owner; hexes can be masked or reweighted; a hex's state can be re-sent on request; the player's sanctions appear on `/v1/players/me`; logs carry one trace ID per request | PR #31, open, CI green |
| Abud (W2) | Gateway + fair-play | The gateway turns away connections above 200 a second and phones reconnect on a shared policy; the detector can change a rule's threshold for one zone when a moderator approves it | Branch `abud`, CI green, no PR yet |
| Fabi (W3) | Engine + bots | Nothing pushed for Week 3 yet | |
| Alex (W4, took over from Capa) | Read side + console | The moderation queue shows each proposal's detector quality; proposals have a read view; the MCP server files capture holds and has the rule, mask and weight tools ready for when the ledger accepts them; a case can carry the hexes behind it | PR #30, merged |
| Alex (W5) | Mobile + agent | The agent asks Gemini, then Groq, about each group of cases and falls back to fixed rules when they fail; Java checks every answer before anything is proposed; every step is stored and can be read back. The app shows a notice when a capture is reversed or a sanction arrives, and lists sanctions on the Profile | PRs #28 and #29, merged |

**Week 3 goal, second half:** on the seeded night the agent proposed a 24-hour suspension for the 7 teleporters, a moderator approved it in the console, and the ledger applied it.

**Still open:** a test on a real phone, the outdoor GPS test, and the hazard tests of the lanes that have not merged yet.

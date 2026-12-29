# Area Rewind

<a href="https://fatlard1993.github.io/ender-index/mod/github/fatlard1993/area-rewind"><img src="https://fatlard1993.github.io/ender-index/badge.svg" alt="Get it on ender index"></a>

Mark areas of the world, then set them back the next time the world starts: **reset** an area, so it generates again the next time someone goes there, or **restore** it to how it was at a past time, from a backup.

![An area shown with /area show: red particles run along the ground on its two edges from a gold post at its corner, with a small stone hut built inside it](screenshots/area-outline.jpg)

A reset shrinks the world on disk, clears away a test build or a griefed hillside, and lets land generate with new terrain after a game update. A restore undoes damage to one place without rolling back everyone else's work.

Everything is done with commands.

## Commands

Anyone can mark and look at areas:

- `/area mark <name> <from> <to>`: an area between two corners. They are ordinary block positions, so `~` works: `/area mark spawn ~-40 ~ ~-40 ~40 ~ ~40`. The height is ignored, since an area runs from the bottom of the world to the top. It snaps out to whole chunks, and the reply says which chunks and blocks it covers. Marking the name of your own area again moves it; an op can move anyone's.
- `/area mark <name> radius <chunks>`: a square of chunks around you, `radius 0` being just the chunk you stand in.
- `/area show <name>`: outlines the area for 30 seconds in particles along the ground, with gold posts at the corners, and says how far away its nearest edge is. Only the edge within 64 blocks of you is drawn.
- `/area list`: every marked area, and who marked it.
- `/area remove <name>`: whoever marked an area can remove it, and so can an op.

Anyone can see the queue too:

- `/area pending`: what is queued, and how the last few jobs went.
- `/area cancel <id>`: takes a job off the queue. Whoever queued it can, and so can an op.

On a server, a reset or a restore is queued by an op unless the server lets more people do it, and nothing changes until the server next restarts.

## In a world of your own

With cheats on, every command is yours. Queue a reset with `/area reset <name>`, then save and quit, and open the world again: the work is done as it opens. A restore, `/area restore <name> <when>`, also needs a copy of the world to read from: a backup folder in `worldFolders`, or a restic repository, in `config/area-rewind-justfatlard.json`. Each world keeps its own areas and queue, so nothing queued in one world touches another.

## With Web Map

When [Web Map](https://github.com/fatlard1993/web-map) is installed too, its page shows the marked areas, and which have a job waiting. Its area button selects an area on the map in whole chunks and gives the `/area mark` command for it. Neither mod needs the other.

## Learn more

- [What changes with an area](docs/what-changes.md): what happens to villagers' beds, workstations and bells, and the seams a reset can leave at the edges.
- [Applying: the next restart](docs/applying.md): for server owners, the three ways to the restart that applies queued jobs, and what happens if one fails.
- [Where restores come from](docs/restores.md): world folders and restic repositories, and undoing a reset or restore.
- [Settings](docs/settings.md): every setting in `config/area-rewind-justfatlard.json`, and where the areas and the queue are kept.

## For server owners

On a server, only the server needs Area Rewind and [Fabric API](https://modrinth.com/mod/fabric-api): players join with an unmodded game.

### Queuing a reset or restore

Queuing changes takes the permission level in the settings, ops by default:

- `/area reset <name>`: queues a reset.
- `/area restore <name> <when>`: queues a restore from the newest copy of the world saved at or before that time, and says which copy it found. `<when>` is `3h ago`, `1d 6h ago`, `90m ago`, `04:30` (the last time the clock read that), `yesterday 04:30`, `2026-12-01 04:30`, or `now`, in the server's time zone.
- `/area snapshots`: the copies of the world there are to restore from, with when each was saved.

### Development

Version targets are in `gradle.properties`. `./gradlew build` builds the mod and runs its tests, which apply resets and restores to region files made for them: chunks swapped and removed, oversized chunks, a failed job leaving the world as it was, and villagers' beds, workstations and bells settled across the area's edge. `./gradlew runGameTest` loads it on a server, and `./gradlew runClientGameTest` queues a reset in a singleplayer world, opens a second world that must not see it, then opens the first again and finds it applied. `./gradlew runServer` starts a test server in `run/`.

### License

MIT, see [LICENSE](LICENSE).

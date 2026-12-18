# Area Rewind

<a href="https://fatlard1993.github.io/ender-index/mod/github/fatlard1993/area-rewind"><img src="https://fatlard1993.github.io/ender-index/badge.svg" alt="Get it on ender index"></a>

Mark areas of the world, then set them back the next time the world starts: **reset** an area, so it generates again the next time someone goes there, or **restore** it to how it was at a past time, from a backup.

![An area shown with /area show: red particles run along the ground on its two edges from a gold post at its corner, with a small stone hut built inside it](screenshots/area-outline.jpg)

A reset shrinks the world on disk, clears away a test build or a griefed hillside, and lets land generate with new terrain after a game update. A restore undoes damage to one place without rolling back everyone else's work.

Everything is done with commands.

## Commands

Anyone can mark and look at areas:

- `/area mark <name> <from> <to>`: an area between two corners. They are ordinary block positions, so `~` works: `/area mark spawn ~-40 ~ ~-40 ~40 ~ ~40`. The height is ignored, since an area runs from the bottom of the world to the top. It snaps out to whole chunks, and the reply says which chunks and blocks it covers. Marking a name again moves that area.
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

## What changes with an area

Villagers remember their bed, workstation and bell by position, and each of those counts how many villagers hold it. After a job:

- a villager that went with the area gives back the bed or workstation it held outside it;
- the area's beds and workstations start out free, and are claimed again by the villagers now in the area, then by villagers within 8 chunks of it who held them before;
- a restored villager keeps a bed or workstation outside the area if it is still there and free;
- any villager whose place is gone or taken forgets it, and goes looking for another.

A villager more than 8 chunks away that still remembers a place in the area is not reached. It finds the place changed when it walks back.

A reset area generates again from the world's seed, so the edges of the area can show seams against the land around it, as any newly generated chunk next to old ones does. A structure that crossed the edge is cut there.

## With Web Map

When [Web Map](https://github.com/fatlard1993/web-map) is installed too, its page shows the marked areas, and which have a job waiting. Its area button selects an area on the map in whole chunks and gives the `/area mark` command for it. Neither mod needs the other.

## For server owners

On a server, only the server needs Area Rewind and [Fabric API](https://modrinth.com/mod/fabric-api): players join with an unmodded game.

### Queuing a reset or restore

Queuing changes takes the permission level in the settings, ops by default:

- `/area reset <name>`: queues a reset.
- `/area restore <name> <when>`: queues a restore from the newest copy of the world saved at or before that time, and says which copy it found. `<when>` is `3h ago`, `1d 6h ago`, `90m ago`, `04:30` (the last time the clock read that), `yesterday 04:30`, `2026-12-01 04:30`, or `now`, in the server's time zone.
- `/area snapshots`: the copies of the world there are to restore from, with when each was saved.

### Applying: the next restart

Queued jobs change nothing until the server restarts. They are applied as it starts, before any world is loaded, by rewriting the saved chunk files on disk, so no chunk is ever swapped under a running game. There are three ways to get there:

- An op who can stop the server (permission level 4) can use `/area restart`, or click **[restart now]** in the reply when they queue something. Everyone is warned, and the server stops 10 seconds later; `/area restart cancel` calls it off. The server must be run by something that starts it again when it stops, such as a systemd service with `Restart=always`. A server started by hand just stops.
- Someone without that permission who queues a job is asking for a restart: every op online who can restart is told, with a button to do it.
- Or the work waits for the server's next restart, such as a nightly one. Set `nightlyRestart` so players are told when that is.

Each job is applied whole or not at all. If anything goes wrong partway, from a damaged region file to a backup that can't be read, the world is left as it was. The job is marked failed with the reason, and the server starts as usual. The server log records each job as applied or failed, `/area pending` shows it, and ops who join afterwards are told how many jobs ran.

An area's chunks change in all three of the files that hold them: the terrain, the entities, and the points of interest (beds, workstations, bells and the like). Region files are rewritten compactly, so a reset makes them smaller, and one left with no chunks is removed.

### Where restores come from

Restores read from copies of the world named in the settings. Each copy counts as saved at one time, and a restore takes the newest one saved at or before the time asked for.

- **World folders**: any copy of a world on disk, such as an unpacked backup, listed in `worldFolders`. Its time is when its `level.dat` says it was last saved. Worlds saved before every dimension moved into the `dimensions` folder are read too.
- **restic**: a [restic](https://restic.net) repository of the world folder. Each snapshot is one copy. Only the region, entity and point of interest files the area needs are pulled out of it, when the job is applied. `restic` must be installed on the server. The repository is only read, never locked, so it can be backed up to while this runs.

With hourly snapshots, a reset or restore can itself be undone by restoring the area from the snapshot taken just before it was applied. Before using this on a world without backups, make one.

### Settings

`config/area-rewind-justfatlard.json`, read when the server starts, so a change takes a restart:

- `queuePermissionLevel`: who may queue resets and restores, and list the copies to restore from: 2, ops, by default; 0 lets everyone.
- `worldFolders`: copies of the world to restore from, as a list of folder paths. `~` stands for the home folder.
- `restic.repository`, `restic.passwordFile`: the restic repository to restore from, and the file holding its password; leave `repository` empty to not use restic.
- `restic.command`: how to run restic, `restic` by default.
- `restic.worldPath`: where the world folder was when the snapshots were taken. Leave it empty when the backups are taken on the same machine. Snapshots of that folder are found whether it was backed up by its full path or by a relative one.
- `nightlyRestart`: when the server restarts by itself each day, such as `05:00`, to tell players when queued work will be applied; empty for no daily restart.

The marked areas and the job queue are kept in `config/area-rewind-justfatlard/`, as `areas.json` and `jobs.json`. They are kept outside the world folder on purpose: putting a whole world folder back from a backup must not bring back jobs that were already applied. In singleplayer each world has its own, in `config/area-rewind-justfatlard/worlds/`, named by the id in the world's `area-rewind-id` file. A copy of the world listed in `worldFolders` that carries another world's id is not offered for restores.

### Development

Version targets are in `gradle.properties`. `./gradlew build` builds the mod and runs its tests, which apply resets and restores to region files made for them: chunks swapped and removed, oversized chunks, a failed job leaving the world as it was, and villagers' beds, workstations and bells settled across the area's edge. `./gradlew runGameTest` loads it on a server, and `./gradlew runClientGameTest` queues a reset in a singleplayer world, opens a second world that must not see it, then opens the first again and finds it applied. `./gradlew runServer` starts a test server in `run/`.

### License

MIT, see [LICENSE](LICENSE).

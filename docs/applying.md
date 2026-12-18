# Applying: the next restart

Queued jobs change nothing until the server restarts. They are applied as it starts, before any world is loaded, by rewriting the saved chunk files on disk, so no chunk is ever swapped under a running game. There are three ways to get there:

- An op who can stop the server (permission level 4) can use `/area restart`, or click **[restart now]** in the reply when they queue something. Everyone is warned, and the server stops 10 seconds later; `/area restart cancel` calls it off. The server must be run by something that starts it again when it stops, such as a systemd service with `Restart=always`. A server started by hand just stops.
- Someone without that permission who queues a job is asking for a restart: every op online who can restart is told, with a button to do it.
- Or the work waits for the server's next restart, such as a nightly one. Set `nightlyRestart` so players are told when that is.

Each job is applied whole or not at all. If anything goes wrong partway, from a damaged region file to a backup that can't be read, the world is left as it was. The job is marked failed with the reason, and the server starts as usual. The server log records each job as applied or failed, `/area pending` shows it, and ops who join afterwards are told how many jobs ran.

An area's chunks change in all three of the files that hold them: the terrain, the entities, and the points of interest (beds, workstations, bells and the like). Region files are rewritten compactly, so a reset makes them smaller, and one left with no chunks is removed.

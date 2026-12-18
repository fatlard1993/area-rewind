# Where restores come from

Restores read from copies of the world named in the settings. Each copy counts as saved at one time, and a restore takes the newest one saved at or before the time asked for.

- **World folders**: any copy of a world on disk, such as an unpacked backup, listed in `worldFolders`. Its time is when its `level.dat` says it was last saved. Worlds saved before every dimension moved into the `dimensions` folder are read too.
- **restic**: a [restic](https://restic.net) repository of the world folder. Each snapshot is one copy. Only the region, entity and point of interest files the area needs are pulled out of it, when the job is applied. `restic` must be installed on the server. The repository is only read, never locked, so it can be backed up to while this runs.

With hourly snapshots, a reset or restore can itself be undone by restoring the area from the snapshot taken just before it was applied. Before using this on a world without backups, make one.

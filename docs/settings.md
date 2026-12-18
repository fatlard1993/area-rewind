# Settings

`config/area-rewind-justfatlard.json`, read when the server starts, so a change takes a restart:

- `queuePermissionLevel`: who may queue resets and restores, and list the copies to restore from: 2, ops, by default; 0 lets everyone.
- `worldFolders`: copies of the world to restore from, as a list of folder paths. `~` stands for the home folder.
- `restic.repository`, `restic.passwordFile`: the restic repository to restore from, and the file holding its password; leave `repository` empty to not use restic.
- `restic.command`: how to run restic, `restic` by default.
- `restic.worldPath`: where the world folder was when the snapshots were taken. Leave it empty when the backups are taken on the same machine. Snapshots of that folder are found whether it was backed up by its full path or by a relative one.
- `nightlyRestart`: when the server restarts by itself each day, such as `05:00`, to tell players when queued work will be applied; empty for no daily restart.

The marked areas and the job queue are kept in `config/area-rewind-justfatlard/`, as `areas.json` and `jobs.json`. They are kept outside the world folder on purpose: putting a whole world folder back from a backup must not bring back jobs that were already applied. In singleplayer each world has its own, in `config/area-rewind-justfatlard/worlds/`, named by the id in the world's `area-rewind-id` file. A copy of the world listed in `worldFolders` that carries another world's id is not offered for restores.

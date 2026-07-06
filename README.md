# Spawner Plus 1.0.28

Fabric mod for Minecraft 26.2.

Features:
- Craftable mob spawners
- Shift + right click colored spawner modes
- Spawn egg drops from player-killed mobs with Looting support
- Silk Touch spawner pickup
- Mod Menu icon and metadata

Fix in 1.0.26:
- Spawn egg drops now use only the post-kill Fabric combat event.
- Removed AFTER_DEATH and ALLOW_DEATH drop hooks to avoid mobs being touched multiple times while vanilla is processing death.
- Keeps the fixed spawn egg lookup from 1.0.25.

Author: HeaVeNxyz


## 1.0.28
- Spawn egg drops are queued after the kill event so mob death is not delayed.
- Removed direct spawnAtLocation usage for eggs.
- Added fast cached spawn egg lookup.


## 1.0.28
- Deferred spawn egg drop processing outside the kill event to avoid death-animation delay.
- Optimized chance roll so Looting reflection is only used when it can affect the result.

<img src="icon.png" alt="Frontier Map" width="160">

# Frontier Map

A custom map mod made specifically for the upcoming **Dustwater** modpack.
Can be used as a standalone map mod if you like it, but don't expect a fully fledged map mod.

No coordinates. No cave layers. Overworld only.

Works client-side only. If it's installed on the server too, it unlocks some extra features (check below).

## Features

- **Minimap** with cardinal points, zoom levels, nearby tamed animals and player radar
- **Full-screen map** that reveals the land while exploring, with waypoints you can share in chat, with colors and custom icons
- **Create integration** (optional): tracks, stations, signals and moving trains on the full-screen map
- **Server-side functionalities**:
  - See players and tamed livestock at any distance
  - Ping a spot on the map for everyone, or pin a known place for a few minutes
  - Explored map and waypoints are also saved on the server
  - Server configuration to disable waypoints, player and animal radars

## For modpack makers

- Add place names, buildings and areas to the map with JSON files in a resource pack: [how to add a location](docs/locations.md)

Minecraft 1.21.1, NeoForge.

## Build

You need JDK 21. `./gradlew build` leaves the jar in `build/libs`.

## License

MIT, see [LICENSE](LICENSE).

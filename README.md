<img src="icon.png" alt="Frontier Map" width="160">

# Frontier Map

A custom map mod made specifically for the upcoming **Frontier Rails** modpack.
You can use it as a standalone map mod if you like it, but don't expect a fully fledged one.

No coordinates. No cave layers. No teleport. Overworld only.

Client-side. If it's installed on the server too, it unlocks some extra features (see below).

## Features

**Map**
- Full-screen map that starts as blank paper and draws the land as you explore it
- Drag, zoom, and a key to follow yourself
- Create tracks, stations, signals and trains, if you have Create

**Minimap**
- Cardinal points and four zoom levels
- Nearby players and tamed animals
- One key to hide it

**Waypoints**
- Pick a name, a color and any item as the icon
- Share them in chat: whoever has the mod clicks and saves
- Small markers in the world that only show up when you look towards them

## With the mod on the server

- See other players and everyone's animals at any distance, horses included
- Animals in unloaded chunks stay on the map in grey, where they were last seen
- Double-click the map to ping a spot for everyone
- Your explored map and waypoints are also saved on the server, so you don't lose them if you change PC
- The server owner can turn off waypoints, players or animals

## For modpack makers

- Add place names, buildings and areas to the map with JSON files in a resource pack
- A small client API to add your own markers, lines and areas

Minecraft 1.21.1, NeoForge.

## Build

You need JDK 21. `./gradlew build` leaves the jar in `build/libs`.

## License

MIT, see [LICENSE](LICENSE).

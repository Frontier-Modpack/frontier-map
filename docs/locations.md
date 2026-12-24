# Adding locations to the map

Place names, building icons and areas are plain JSON files in a resource pack: no code needed. One file is one location.

They are read by the client, so every player needs the resource pack (in a modpack, ship it with the pack). They show in every
world, at the coordinates you write: this is meant for packs with a world of their own. The map covers the Overworld only.

## Your first location

1. Make a resource pack with these files. `mypack` is your namespace, use your own.

   ```
   my_resource_pack/
   ├── pack.mcmeta
   └── assets/
       └── mypack/
           └── frontier_map/
               ├── labels/      place names
               ├── buildings/   building icons
               └── zones/       areas you can point players to
   ```

2. Write `pack.mcmeta` (34 is the number for Minecraft 1.21.1):

   ```json
   { "pack": { "pack_format": 34, "description": "Locations for my map" } }
   ```

3. In game, stand where you want the name and press F3 to read X and Z. Then write
   `assets/mypack/frontier_map/labels/old_mill.json`:

   ```json
   {
     "kind": "place",
     "name": "Old Mill",
     "at": [-882, 2021],
     "radius": 32
   }
   ```

4. Turn the resource pack on, or press F3+T if it is already on. Walk to the place: the name appears on the full-screen map
   once you are within the radius. If you don't see it, zoom in: small places only show from close up.

   ![The name Old Mill written on the map by a river](images/first-location.png)

The file name is the id: this one is `mypack:old_mill`. Use lowercase letters, numbers and `_`.

## Place names (`labels/`)

A name is hidden until the player walks there, then it stays.

| Key | What it does |
|---|---|
| `kind` | Required. The look of the name and the zoom levels where it shows, see below |
| `name` | The name, the same in every language |
| `translate` | A language key, instead of `name` |
| `biome` | A biome id, instead of `name`: uses the biome's own name |
| `at` | `[x, z]`, a point |
| `area` | `[minX, minZ, maxX, maxZ]`, a rectangle. Add `at` to choose where the name is written |
| `path` | `[[x, z], [x, z], ...]`, a line such as a river or a road: the name runs along it |
| `radius` | How close the player must get, in blocks. Each kind has its own default |
| `width` | Only with `path`: how wide the river or road is, in blocks. Default 4 |
| `min_zoom`, `max_zoom` | Show the name at other zoom levels, in screen pixels per block |
| `enabled` | `false` switches the file off |

One of `name`, `translate` or `biome` and one of `at`, `area` or `path` are needed.

| Kind | Good for | Default radius | Shows at zoom |
|---|---|---|---|
| `town` | Towns | 80 | 0.25 – 0.5 |
| `region` | Valleys, forests, large areas | 120 | 0.25 – 1 |
| `water` | Lakes and rivers | 24 | 0.5 – 8 |
| `peak` | Mountains | 40 | 0.5 – 4 |
| `place` | Any other place | 32 | 1 – 8 |
| `mine` | Mines | 32 | 1 – 8 |
| `deposit` | Ore deposits | 24 | 2 – 8 |
| `ruin` | Ruins | 24 | 2 – 8 |
| `street` | Streets | 16 | 4 – 8 |

The zoom goes from 0.25 (far) to 8 (close).

A river:

```json
{
  "kind": "water",
  "name": "Willow River",
  "path": [[-767, 1798], [-860, 1837], [-862, 1950], [-858, 2020], [-868, 2070], [-930, 2135]],
  "width": 30
}
```

A forest:

```json
{
  "kind": "region",
  "name": "Whispering Woods",
  "area": [-880, 2100, -600, 2300]
}
```

The three examples on the map:

![Old Mill, Willow River and Whispering Woods on the full-screen map](images/place-names.png)

## Building icons (`buildings/`)

A small icon on the map and the minimap, with the name when you hover over it on the full-screen map.

`assets/mypack/frontier_map/buildings/blacksmith.json`:

```json
{
  "icon": "anvil",
  "name": "Blacksmith",
  "at": [-936, 2010]
}
```

The blacksmith is the anvil, next to four other buildings made the same way:

![Five building icons on a village: bell, wheat, anvil, bed and crate](images/buildings.png)

| Key | What it does |
|---|---|
| `icon` | Required. One of the icons below, or your own as `mypack:my_icon` |
| `name` or `translate` | Required. The name, or a language key |
| `at` | Required. `[x, z]`, the middle of the building |
| `found_with` | The id of a place name: the icon stays hidden until the player has found that place |
| `order` | Which icon wins when two would overlap, the higher one. Default 50 |
| `enabled` | `false` switches the file off |

Without `found_with` the icon is there from the start.

Icons included: `anvil`, `axe`, `bed`, `bell`, `coffin`, `coin`, `crate`, `cross`, `deed`, `fish`, `gear`, `glass`, `ham`, `horseshoe`, `house`, `longhorn`, `miner_hat`, `newspaper`, `rifle`, `sack`, `scales`, `slate`, `spool`, `star`, `target`, `telegraph`, `train`, `watch`, `wheat`.

Your own icon is a 14×14 PNG in `assets/mypack/textures/gui/building/my_icon.png`.

## Areas (`zones/`)

An area is never on the map by itself: you open it from a command, for example to show players roughly where to look without
giving away the exact spot.

`assets/mypack/frontier_map/zones/lost_camp.json`:

```json
{
  "center": [-760, 2190],
  "radius": 60
}
```

Instead of `center` you can use `path` (a line, widened by the radius) or `area` (a rectangle). The default radius is 48.

`/frontier_map_zone mypack:lost_camp medium` opens the map on it. The size is `small`, `medium` or `large`: the vaguer the
hint, the larger the area.

![An orange circle over a forest on the map](images/area.png)

It is a client command, so use it in the click event of a chat message or a book:

```
/tellraw @a {"text":"[Show on map]","color":"gold","clickEvent":{"action":"run_command","value":"/frontier_map_zone mypack:lost_camp medium"}}
```

Place names work too: `/frontier_map_zone mypack:old_mill small`.

## Changing or hiding a location

A resource pack above another one can replace any file with the same path. To hide a location from another pack, write a file
with the same path and only this inside:

```json
{ "enabled": false }
```

## It doesn't show up

- Look for `Frontier Map: skipped` in `logs/latest.log`: a file with a mistake is skipped, and the line says why
- `Frontier Map: 3 place names loaded` in the same log tells you how many were read
- Check the zoom level, and that you have walked within the radius
- Check that the resource pack is on

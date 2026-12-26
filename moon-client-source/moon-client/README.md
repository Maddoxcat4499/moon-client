# Moon Client (Minecraft 1.21.11, Fabric)

A schematic autobuilder with smooth camera movement and a varied placing rhythm.
Works in singleplayer worlds (including ones you open to LAN). It does not run on servers.

## Get the .jar (free, nothing to install)
1. Make a new repository on github.com.
2. Unzip this folder, then use "uploading an existing file" and drag in everything inside it,
   including `.github` (on Mac press Cmd+Shift+. to see it).
3. Open the Actions tab and wait for "Build Moon Client" to finish.
4. Open that run and download `moon-client-jar`. Unzip it to get `moon-client-1.0.0.jar`.

## Or build on your PC
Install JDK 21 and Gradle 9.2.1, run `gradle build`, and take the jar from `build/libs`.

## Play
1. Install Fabric Loader for 1.21.11, then put Fabric API and the Moon Client jar in `mods`.
2. Put `.litematic` files in `.minecraft/schematics`.
3. In a world press Right Shift, click a schematic, then Start.
   "Move here" resets the build site to in front of you. "Get blocks" fills your inventory (creative).
   The last button cycles Relaxed, Normal and Focused.
4. To pause, press Right Shift and click Pause.

Keep "Sneak" set to Hold, not Toggle, in the controls menu. Keep a stack of dirt in your inventory
(or be in creative) — it's used as a throwaway block to climb up to high parts of the build.

## How this version works
- **No flying.** It walks, builds up a column of dirt under itself to reach anything too high to jump
  to, and breaks that dirt again once the whole schematic is finished.
- **Layer by layer**, lowest row first, so each floor is finished before it climbs higher.
- **A see-through hologram of the schematic**, like Litematica's preview, appears over the build site as
  soon as you load it, even before you press Start. The very next block gets a bright outline, and while
  it's walking you'll see a red trail with small arrows showing where it's headed.
- **A small HUD** in the top-left corner shows Building/Paused and a progress bar whenever a schematic is
  loaded, even with the menu closed.
- **Waterlogged blocks** (leaves, stairs, fences, walls...) get placed first, then waterlogged with a
  water bucket as a second pass. **Water and lava source blocks** are placed with buckets; a flowing
  (non-source) fluid in a schematic can't be forced down directly, so those spots are left for the
  real water/lava to spread into on its own.
- Placement aims at a block's real shape rather than assuming a full cube, so it can click the thin top
  of a torch, a fence post, a slab, and so on, instead of swinging at empty air above it.

## Limits and things still worth testing
This build has not been tried in a running game yet — the logic that doesn't depend on Minecraft itself
(reading .litematic files, pathfinding, camera easing) is covered by automated tests, but the parts that
drive the player (walking, scaffolding up, aiming, placing, cleanup) have only been checked by hand against
the game's source names. If something behaves oddly, especially the dirt-climbing or the water/lava
handling, send me what happened and I'll fix it.
- The hologram is the part most likely to need a follow-up fix: Minecraft's rendering system changed a
  lot in late 2026, and this is the one piece of the mod built against that newer system without being
  able to see it run. If it doesn't appear, appears solid instead of see-through, or looks glitchy, tell
  me exactly what you saw.
- It can climb straight up to reach a spot, but it won't bridge sideways across a gap — builds with large
  overhangs or floating sections may still leave some blocks unreachable.
- Redstone wiring/power states, entities, and container contents are not copied.

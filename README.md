# Glitches & Dupes

A Fabric mod for Minecraft **1.21.11** that adds new glitches and dupe methods to the game.
There are **no keybinds**. Every method is done by hand in the world, with timing, block setups,
portals, pistons and hoppers, like a real glitch.

When you pull one off, your action bar flashes **DUPE: ...** or **GLITCH: ...**.
Type `/glitchdupes` in game for a short list.

Install: drop the jar and Fabric API into `.minecraft/mods`. It works in singleplayer and on your own
server (install it on the server; players don't need it on their client).

---

## Dupes

### 1. Chest Snap (hopper timing)
1. Place a **chest or barrel** on top of a **hopper**.
2. Point the hopper into another chest, so it keeps draining the top chest.
3. Fill the top chest.
4. Break the top chest **right as the hopper pulls an item** (there's a ~3 tick window every 8 ticks).
   Use an axe so it breaks fast, and keep trying.

Result: the chest's contents drop **twice**. If you miss, the action bar says "Too late...".

### 2. Portal Echo (portal desync)
1. Stand next to a lit **nether portal** (end portals work too).
2. Throw (Q) the item or stack into the portal.
3. Walk into the portal after it **within 7 seconds**.

Result: when you come out the other side, a second copy of what you threw pops out next to you.

### 3. Frame Flicker (item frame)
1. Hang an **item frame** on a block and put an item in it. A slime block or anything you can mine instantly is easiest.
2. **Crouch** and punch the frame so the item pops out.
3. Mine the block the frame hangs on **within 0.75 seconds**.

Result: the item drops a second time.

### 4. Rail Wreck (minecart)
1. Build a track with a **powered activator rail** in it (a lever or redstone torch next to it).
2. Fill a **chest minecart** (hopper minecarts work too) and send it down the track.
3. Break the cart in **one hit while it's rolling over the powered activator rail**.
   A sword does it in one hit.

Result: the cart spills its inventory twice.

### 5. Piston Crush (shulker box)
1. Place a filled **shulker box** in front of a **piston**.
2. Stand within 4 blocks and **crouch**.
3. Fire the piston so it crushes the box.

Result: the shulker box (with everything inside) drops twice.

---

## Glitches

### 1. Speed Glitch (ice)
1. Sprint on **any ice** (ice, packed ice, blue ice).
2. Tap **crouch 3 times within one second**.
3. Keep holding forward.

Result: your speed ramps up to +150% over 2 seconds and stays while you hold forward (up to 45 s).
Let go of forward and it wears off.

### 2. Trapdoor Clip (wall phase)
1. Put a **trapdoor on a wall at head height**.
2. Face the wall, **crouch**, and make sure your **hand is empty**.
3. Flick the trapdoor (right-click) **twice within half a second**.

Result: you phase through the wall, up to 3 blocks thick, if there's a 2-block-tall space behind it.

### 3. Scroll Cancel (no fall damage)
1. Fall from a height.
2. Right before you land, **scroll your hotbar wildly** (4+ slot changes in the last second).

Result: the fall damage never arrives.

### 4. Pearl Freeze (pearl stasis)
1. Throw an **ender pearl**.
2. Within half a second, switch to an **empty hotbar slot** and **crouch**.
3. The pearl freezes in mid-air. It stays frozen while you stay crouched (up to 60 s).
4. Stand up and it keeps flying from where it stopped.

### 5. Slab Launch (super jump)
1. Stand on a **bottom slab** and **crouch for 2 seconds** until it charges (chime + sparkles).
2. Let go of crouch and **jump within a quarter second**.

Result: you're launched high in the direction you're looking. The landing does no damage.

---

## Building
GitHub Actions builds the jar on every push to `main`, runs a dedicated-server smoke test,
and pushes the jar to the `out` branch. Push to `release` to publish a GitHub release.

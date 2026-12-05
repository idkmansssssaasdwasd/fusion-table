# Fusion Table (Fabric 1.21.11)

## Build it on GitHub (no installs)
1. Create a new empty repository on github.com.
2. Upload everything from this folder (drag the files and folders in, then Commit).
   Make sure `.github/workflows/build.yml` came along. If not: Add file -> Create new file,
   name it `.github/workflows/build.yml` and paste the contents of that file.
3. Open the **Actions** tab. The "build" run starts by itself (about 3-5 min).
4. When it is green, open the run and download **fusiontable-jar** at the bottom.
   Unzip it and use the jar that does NOT end in `-sources`.
5. If the run is red, open it, copy the red error text and paste it back to Claude.

## Features
- Craft recipe unchanged (netherite / nether star / diamond blocks / enchanting table / crying obsidian).
- Right-click a placed Fusion Table: 6-row GUI with live result preview, cost panels, FUSE button and a 5-page in-game Guide. No commands needed.
- Anvil can no longer add enchantments the item cannot naturally hold (fusion-only).
- Riptide: right-click a mace or sword in rain/water to launch.
- Channeling: lightning on hit (melee + bow/crossbow arrows) in rain (config: thunder only).
- Loyalty: arrows from a bow/crossbow fly back to you.
- Config: `config/fusiontable.json` (created on first start; your old one is reused).

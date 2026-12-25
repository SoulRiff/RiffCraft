# RiffCraft

**Plug your real guitar into Minecraft.** Play live through your audio interface: your signal runs through in-game pedals, amp heads and cabinets, comes out of the speakers in the world, and in multiplayer you can let friends nearby hear it live too.

[![Release](https://img.shields.io/github/v/release/SoulRiff/RiffCraft?label=download)](https://github.com/SoulRiff/RiffCraft/releases/latest)
![Minecraft 1.21.1](https://img.shields.io/badge/Minecraft-1.21.1-62B47A)
![NeoForge | Fabric](https://img.shields.io/badge/loader-NeoForge%20%7C%20Fabric-informational)
[![License: MIT](https://img.shields.io/badge/license-MIT-blue)](LICENSE)

[中文](README.md) · English

![A stage with guitars, combo amps, two heads on 4x12 cabinets and a pedalboard](docs/images/stage.jpg)

| Pedalboard | Guitars | Recording desk, record player, disc burner |
|:---:|:---:|:---:|
| ![Large pedalboard with ten pedals](docs/images/pedalboard.jpg) | ![Fourteen guitars on wall hangers](docs/images/guitars.jpg) | ![Recording desk, monitor speakers, record player and disc burner](docs/images/studio.jpg) |

| Amp panel | Pedal panel | Desk panel |
|:---:|:---:|:---:|
| ![Combo amp screen](docs/images/ui-amp-en.png) | ![Pedal screen](docs/images/ui-pedal-en.png) | ![Recording desk screen](docs/images/ui-desk-en.png) |

<sub>In-game screenshots with vanilla lighting, no shaders.</sub>

---

## Quick start

1. Download the jar for your loader from [Releases](https://github.com/SoulRiff/RiffCraft/releases/latest) and drop it into `.minecraft/mods`:
   | File | Loader | Also needs |
   |---|---|---|
   | `riffcraft-neoforge-1.21.1-<version>.jar` | NeoForge 1.21.1 | — |
   | `riffcraft-fabric-1.21.1-<version>.jar` | Fabric Loader ≥ 0.16.14 | Fabric API |
2. Plug your guitar into your audio interface, start the game and press **K**: the first time opens a 5-page setup wizard (pick input device → check signal → listen → latency → done), and you can skip to the full settings from any page; after that K goes straight to the settings menu, and the "Setup wizard" button in its title bar reruns it.
3. **Guitar in your off hand, pick in your main hand, right-click to play.** Cable the guitar into pedals and an amp, and the sound comes out of the cabinet.
4. Not sure what's next? Press **L** and open the **RiffCraft** tab in the vanilla advancements screen: it walks you from First Guitar to playing a disc. Every survival recipe is in the recipe book, unlocked as soon as you enter a world.

> You need a guitar and an input your computer can see (an audio interface is best). Headphones beat speakers, since they avoid feedback.
> To avoid hearing yourself twice, turn off your interface's Direct Monitor, don't run an external amp sim or IR, and send a clean DI signal.
> macOS asks for microphone permission the first time; on Windows, turn on "Let desktop apps access your microphone".

## What's inside

**Instruments**
- **77 guitars** (23 models in their factory finishes), electric and acoustic. Every brand and model is a tribute name, and the shapes are measured from real photos and openly licensed outlines. Hover for a summary, hold Shift for the full spec sheet.
- Playing poses and strumming in first and third person; six pick gauges.
- **Strings wear out**: a guitar needs strings to play, and they wear with use, so restring now and then. An unstrung guitar shows its broken strings in the inventory. **Sixteen strap colours**, visible on the guitar.
- **Pickup matching**: tell the game in the K menu what pickups your real guitar has, and each in-game model gets its own pickup character.
- **Acoustic body simulation**: acoustic models add a voicing for their body shape (dreadnought, jumbo or cutaway GA), with air resonance, top resonance, high-end sparkle and short in-body reflections, so an electric DI sounds like an acoustic.

**Pedals and amps**
- **12 pedals**: overdrive, two distortions, fuzz, compressor, chorus, phaser, auto-wah, delay, reverb, noise gate and a tuner (mutes the output and shows the note on screen). Stomp them with the footswitch key (Space on NeoForge, G on Fabric).
- **5 amps**: a British head in the JCM800 spirit, an American clean combo (Twin-style), a class-A combo (AC30-style), a high-gain head (Rectifier-style) and a thick British head (Rockerverb-style), plus 4x12 cabinets. The tube modelling runs 4x oversampled, so the breakup doesn't sound digital.
- **Hardware-style screens**: amp and pedal screens are the actual front panels, with knobs you drag.

**Cables and display**
- Instrument, patch and speaker cables hang and sag; three pedalboard sizes; a wireless receiver; and if the signal breaks, the game tells you which link is broken.
- Guitar stand, wall hanger and glass display case.
- Survival recipes and block drops.

**Graphics**
- Block, item and guitar textures ship LabPBR normal and specular maps and indicator lights glow, so shader packs and vanilla-style PBR resource packs work.

**Multiplayer and addons**
- **Live multiplayer audio**: hear nearby players' processed guitars in real time (see below).
- **Four-track recording desk**: record a loop song together, one track each; every track leaves a projected player who plays along (see below).
- **Open API** (v2, shared by both loaders): addons can add pedals, amps and guitars, insert processing into the signal chain (loopers, recording), and listen to output and play events. See [docs/EXTENDING.md](docs/EXTENDING.md) §0.

## Live multiplayer audio

- When another player strums, you hear their **processed** guitar live if you're nearby (48 blocks by default), with distance fade and left/right panning. **Listeners don't need an audio interface**; ordinary headphones or speakers are enough.
- **K** → "Other players": an on/off switch, volume (0–200%), per-player mute, and the output status.
- **Privacy**:
  - **Asks first**: the first time you play, test the input or open the setup wizard, the game explains that it will read your audio interface or microphone. Nothing is opened until you click "Turn on audio input".
  - **Always visible**: while a device is capturing, a small orange microphone shows in the bottom-left corner (except when you hide the HUD with F1).
  - **Not shared by default**: other players can't hear you, and nothing is encoded or uploaded. To let nearby players listen, press **K** and turn on "Let nearby players hear me"; the first time your playing is sent on a server, chat tells you once more. A singleplayer world that isn't open to LAN never uploads.
  - Tracks you record at a recording desk are saved in the world or on the server you play on, whatever this switch says.
- **Server owners**: switch it off or tune it in `config/riffcraft-server.json` under `liveAudio` (`enabled`, `range` 8–48 blocks, `maxBytesPerSecond`). Each player hears at most the 8 nearest players at once.
- **Versions**: 0.2.0 adds new blocks and items, so the server and every player need to update to 0.2.0.
- **Bluetooth headsets**: don't use the headset's own microphone as the input. That switches it to hands-free "call mode", with poor sound and high latency. The K menu warns you when it spots this.

## Four-track recording desk

Gather around one desk and record a loop song together, one track each. Every track leaves behind a "projected player" who replays that take in sync with its sound.

- **Place a desk**: the recipe is black concrete, redstone, a note block and iron ingots. The desk is a single-block host; right-click to open it, and the screen is the recorder's front panel.
- **Monitor speakers**: a separate craftable block you put beside the desk. On each side the host pairs the nearest speaker within 2 blocks on every axis (left/right as seen facing the desk's front; a speaker straight in front, behind or above does not count, and a speaker belongs only to its nearest host). A paired speaker's LED lights. With both speakers paired, desk playback comes out of the speakers, panned by where each projection stands (full pan at 4 blocks); otherwise it comes from the projections as before. The linked player who is ready, counting in or recording hears the speakers without distance falloff. The record player always plays from its projections.
- **Form a band**: whoever places the desk is the leader and can add players within 16 blocks as band members (op level 2 counts as leader). Everyone else can listen and watch.
- **Set the groove**: BPM (40–240), bars (1–32, 4/4 only) and a metronome switch. Once the first track is down, tempo and length are locked; "Clear all" is the only way to change them.
- **Connect to the desk**: get your signal into the desk in one of three ways.
  - Wired: amp head SPEAKER_OUT to the desk's SPEAKER_IN with a speaker cable; the combo amp's OUT jack to the desk's IN with an instrument cable. A guitar plugged straight into the desk's IN gives a **dry** signal (no amp sim, no panning).
  - Wireless via a receiver: as before, the receiver feeds pedals/amp and the amp goes to the desk.
  - Wireless direct: **sneak + right-click the desk while holding the guitar** to pair. A plain right-click still opens the panel.
  - When the chain ends at the desk, your live playing sounds from the desk's own position and the cab/combo speaker stays silent; the monitor speakers carry only the desk's song playback.
- **Record**: press "New track" in the panel's bottom bar to make a reservation (disabled until you are connected, with the status line "Plug in first (cable or wireless)"; it turns into "Cancel" afterwards; one reservation per player, dropped on logout). While you hold a reservation a HUD dot shows bottom-left: green = ready, blinking red = count-in, red = recording, grey = uploading, yellow = someone else is recording on that desk. Then **walk anywhere within 32 blocks and start playing (right-click)**: one bar of count-in, then one full loop; the projection stands where you recorded. One person records at a time, one track each; the metronome and the other tracks play only in your headphones. Unplugging, leaving 32 blocks, a lost heartbeat for 5 s or pressing Cancel mid-take voids the take and returns you to green.
- **Move projections**: in the desk panel click a track's name to select it, then use the arrow keys and the turn keys (each press moves 0.5 block or turns 15 degrees; directions are from the viewpoint of a player standing in front of the desk facing it; offsets are capped at 34 blocks). Members can move only their own tracks; the leader can move all.
- **Projected players**: each track leaves a translucent projection where the recorder stood, wearing their skin and holding the guitar they played, replaying their moves; its sound comes from where it stands. Your latency is measured and compensated automatically: the guitar's input latency plus the latency of the output the metronome plays through, so a note you played on the beat plays back on the beat. **Record with wired headphones**: Bluetooth output latency (100–250 ms) is not reported by the system, so takes recorded with Bluetooth headphones land late.
- **Mixing**: mute, solo and volume per track. Members can change the volume of, and delete, only their own tracks; the leader can delete any track, clear the song, manage members and rename the song.
- **Export WAV**: mixes one loop to a stereo WAV in `<game folder>/riffcraft/exports/`; click the file name in chat to open it.
- **Redstone**: a redstone signal plays the song, and it stops when the signal goes away (no permission needed).
- **Saved with the world**: songs live in the world folder (`data/riffcraft/songs/`), so songs, tracks, projections and members survive a rejoin or a server restart. Breaking the desk keeps the song for 7 days by default.
- **Server owners**: set the limits in `config/riffcraft-server.json` under `songs` (`maxTracks` per song, default 8; `maxTrackSeconds` per track, default 60; `maxBytesPerSong`, default 4 MB; `orphanDays` to keep a broken desk's song, default 7).

## Discs

Turn a desk song into something you can share and replay.

- **Burn**: press "Burn disc" on the recording desk (its tribute name is TAPEWELL TW-4) and use one **Blank Disc** from your inventory to copy the song onto a **Master Disc**. Later desk edits leave the disc unchanged — it stores a copy of that moment. The leader and band members can both burn.
- **Record player (SPINWELL SW-12)**: one block. Put a Master Disc in and it plays the loop in the world (like a vanilla jukebox; anyone can use it, and redstone starts/stops it). An empty-hand right-click opens its panel, even with no disc: it shows the title and track list, the same move keys for each projection, "Reset" to remove the adjustments and "Eject disc". Adjustments are stored on the block and cleared when the disc changes or the block breaks. A disc whose recording isn't in this world can't be inserted.
- **Disc burner (GROOVEWELL GL-70)**: 2 blocks wide, 1 high. **Export** the Master Disc in your main hand as a `.riffsong` file (saved to `riffcraft/songs`; click the file name in chat to open it), or **import** a shared `.riffsong` to burn a new Master Disc from a blank. **The label colour is chosen at the burner**, stored on the disc item and never in the snapshot. Imports are limited by the server: a cooldown (default 60 s), a daily cap (default 10) and a file size cap (derived from the server's `songs` limits).
- **Worlds from 0.2.0 test builds**: the extra cells of the larger record players, desks and burners in early test builds vanish on load without drops; songs and discs stay, and each old full-size desk drops 2 monitor speakers once.
- **Snapshot disk use**: every burned disc stores an immutable copy under `<world folder>/data/riffcraft/discs/<disc id>/` (song.json plus the tracks). There is **no garbage collection yet**, so old discs you no longer need stay on disk.

## Low-latency audio on Windows (WASAPI)

On Windows the native WASAPI backend is the default ("Backend: Auto"). With a USB interface in exclusive mode the round trip is about **22 ms**, against roughly 100 ms on the old OpenAL path.

- **For exclusive mode**, pick your interface **explicitly as Output** in the K menu (leaving Output on Default never goes exclusive). Exclusive mode is only used when the guitar output is **not** the device Minecraft plays through, so game sound is never taken away. When they're the same device, output switches to shared low-latency (about a 10 ms period). If you make the interface the Windows default playback device while it is held exclusively, the guitar gives up exclusive mode, moves to shared, and game sound comes back.
- **Recommended setup**: a wired interface and headphones, with game sound on a different device (Options → Music & Sounds → Output Device).
- **Failures never crash the game**: any failure falls back to OpenAL. After changing or replugging a device, press **Retry WASAPI** in the K menu instead of restarting.
- If exclusive mode crackles constantly, this is detected in the first seconds of playing: that device switches to shared low-latency and is remembered until you press "Retry WASAPI". When exclusive capture starts, the input stays muted for about 0.8 s and then fades in, to skip the interface's start-up noise.
- Crash guard: if the previous run crashed inside WASAPI (lock file `config/riffcraft-wasapi.lock`), this launch uses OpenAL and tells you once.

## Troubleshooting

| Symptom | Try this |
|---|---|
| The level meter doesn't move | Check the input device and channel in the K menu, and the macOS / Windows microphone permission |
| You hear yourself twice / echo | Turn off Direct Monitor on the interface; don't also run an external amp sim |
| High latency | On Windows, use a wired interface picked as Output for exclusive mode; avoid Bluetooth; the K menu shows a latency estimate |
| Constant crackle | Raise the buffer in the K menu; on Windows it falls back to shared low-latency automatically, or press "Retry WASAPI" |
| A projected player sounds early or late | Takes are compensated automatically for the guitar's input latency plus the latency of the output the metronome plays through; takes recorded on Bluetooth headphones land late (their 100–250 ms output latency isn't reported), so re-record with wired headphones, and re-record after changing device or buffer |
| Can't hear other players | Make sure both sides run the same version; the player must turn on "Let nearby players hear me" in the K menu (off by default); the listener checks K → "Other players" (switch, volume, distance), and whether the server turned off `liveAudio` |

## Shaders and Fabric notes

- **Shaders**: on NeoForge, use Sodium + the NeoForge build of Iris. On Fabric, use Sodium 0.6+ and Iris; Sodium 0.6+ implements the Fabric Rendering API, so LEDs glow without Indium. Any LabPBR shader pack works.
- **Differences on Fabric**:
  - The footswitch key defaults to **G**, because Fabric has no key-conflict context. Rebinding it to Space breaks either jumping or the footswitch.
  - LEDs and gem lights glow through the Fabric Rendering API, which needs vanilla's Indigo or Sodium 0.6+.
  - Guitar displays skip frustum culling on Fabric (the distance limit still applies).

## Building from source

```bash
./gradlew :neoforge:runClient   # dev client (NeoForge)
./gradlew :fabric:runClient     # dev client (Fabric)
./gradlew build                 # both jars: neoforge/build/libs/, fabric/build/libs/
```

- Java 21. Layout: `common/` (all game code and assets) plus `neoforge/` and `fabric/`; see [docs/ARCHITECTURE-AND-PORTING.md](docs/ARCHITECTURE-AND-PORTING.md) §0.
- Models, textures, language files and recipes are produced by the Python generators in `tools/` (Python 3 + Pillow), never hand-painted.
- Settings live in `config/riffcraft-client.json`. An old `riffcraft-client.toml` is migrated once on first launch and left in place.

## Docs

| Document | What's inside |
|---|---|
| [docs/EXTENDING.md](docs/EXTENDING.md) | Addon API; adding guitars, pedals, amps and new devices; where a looper, drum machine or Create integration would plug in |
| [docs/ARCHITECTURE-AND-PORTING.md](docs/ARCHITECTURE-AND-PORTING.md) | Architecture, the audio engine, a porting checklist for other versions and loaders, lessons learned |
| [CONTRIBUTING.md](CONTRIBUTING.md) | Rules and test commands for contributors |
| [CREDITS.md](CREDITS.md) | Asset sources and licences |

Most docs are written in Chinese with English headings; English contributions to the docs are very welcome.

## License

[MIT](LICENSE), except headstock outline data derived from CC BY-SA sources (see [CREDITS.md](CREDITS.md)), which stays CC BY-SA.
Live audio bundles Concentus (a pure-Java Opus port, BSD-3-style licence).

Made by Kai (SoulRiff). Issues and pull requests welcome.

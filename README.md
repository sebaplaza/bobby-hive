# Bobby Hive

A client-side Fabric mod that shares the chunk cache of [Bobby](https://modrinth.com/mod/bobby) between the
Minecraft clients on your local network. What one player sees, the others see too, even on a public server
where you cannot install mods.

Bobby already keeps the chunks you visited, so you can see further than the server's view distance.
Bobby Hive lets the PCs in your home pool those caches.

## How it works

1. Each client announces itself every 2 seconds with UDP multicast (`239.255.66.77:25570`). There is nothing
   to set up.
2. **Real-time sharing.** About 2 seconds after the server sends a chunk (time for the client to compute its
   light), Bobby Hive asks Bobby to save it. Bobby also saves every chunk when it unloads. Every chunk Bobby
   saves goes over TCP to the other PCs in the same world.
3. **Requests.** Every second, each client looks for the chunks it does not have around the player, up to
   2 × its render distance. It asks the other PCs in the same world for them, nearest first. A PC that has
   some of them sends them. A new request replaces the old one, because the player moved.
4. The PC that gets a chunk stores it in its Bobby cache and shows it if it is inside its render distance.

### Which copy wins

- On screen, a chunk from the server always wins over a chunk from a peer.
- In the cache, the newest copy wins. Each chunk has an age: the time when a client got it from the server.
  The age does not change when a PC forwards the chunk. A PC keeps a chunk from a peer only if it is newer than
  its own copy. Bobby Hive keeps these ages in `bobbyhive-index.bin`, next to Bobby's region files.
- The age uses the clock of each PC. Keep the clocks in sync (NTP is on by default on most systems).

### Which PCs share

Two PCs share chunks only when they run the same Minecraft version and play in the same world: same seed hash
(sent by the server) and same dimension. The server address does not matter: `example.org` and
`play.example.org` give the same world.

## Install

Put these in the `mods/` folder of each client: Bobby, Fabric API, and the Bobby Hive jar for your Minecraft
version. Mod Menu and Cloth Config are optional: they add a settings screen.

| Minecraft | Jar |
|---|---|
| 1.21 – 1.21.1 | `bobbyhive-*+mc1.21.jar` |
| 1.21.2 – 1.21.3 | `bobbyhive-*+mc1.21.2.jar` |
| 1.21.4 | `bobbyhive-*+mc1.21.4.jar` |
| 1.21.5 | `bobbyhive-*+mc1.21.5.jar` |
| 1.21.6 – 1.21.8 | `bobbyhive-*+mc1.21.6.jar` |
| 1.21.9 – 1.21.10 | `bobbyhive-*+mc1.21.9.jar` |
| 1.21.11 | `bobbyhive-*+mc1.21.11.jar` |

Your firewall must let through UDP port 25570 (discovery) and incoming TCP on a random port. The game log shows
the port: `Bobby Hive listens on TCP …`.

## Settings

In Mod Menu (needs Cloth Config too), or in `config/bobbyhive.properties`:

| Setting | Default | What it does |
|---|---|---|
| `enabled` | `true` | LAN sharing on or off. Bobby works as usual either way. |
| `radiusFactor` | `2` | Request radius, as a multiple of your render distance (1 to 4). |
| `sendRate` | `100` | Maximum chunks per second sent to each PC that asks. Lower it if the game lags. |
| `shareRate` | `100` | Maximum chunks per second shared in real time. |

## Debugging

- F3 screen: Bobby's line ends with `| Hive: Alex ↑45 ↓310`: player name, chunks sent to that PC, chunks received
  from that PC and kept. `✗12` counts received chunks that were dropped (other world, dimension or version).
  `sync 1234` counts the chunks that PC asked for and that are still to check or send. `Hive: no peers` means
  no other PC was found.
- Game log: `Bobby Hive peer found: <name> at <ip>:<port>` for each new PC, and once a minute a summary like the
  F3 line when chunks moved.

## Privacy and trust

- Each client announces on the LAN its player name, its TCP port, and a key for the world it plays in (game
  version, seed hash, dimension).
- Bobby Hive accepts connections only from private, link-local and loopback addresses. It trusts the PCs on
  your LAN: a PC on the LAN can send fake chunks. They only change what you see. Nothing goes to the server.

## Limits

- Bobby's dynamic multi-world mode is not supported.
- Two different servers with the same seed hash give the same key. If two PCs play on those two servers at the
  same time, their chunks mix.
- Bobby Hive uses internal classes of Bobby 5.2.x. A new Bobby version can break it.
- Chunks received from far away go to the cache only. Map mods such as Xaero's World Map draw them when you get
  near them.

## Build

```sh
./gradlew build              # Minecraft 1.21.11
./gradlew build -Pmc=1.21.4  # another group, see versions/
./build-all.sh               # every group, into dist/
MODRINTH_TOKEN=… ./publish-all.sh   # upload every group to Modrinth
```

## License

LGPL-3.0-or-later, like Bobby. See `LICENSE` and `COPYING`.

**Share [Bobby](https://modrinth.com/mod/bobby)'s chunk cache between the Minecraft clients on your local network.** What one player explores, the others see too, even on a public server where you cannot install mods.

Bobby keeps the chunks you visit, so you can see further than the server's view distance. Bobby Hive lets the PCs in your home pool those caches. Play with your family or your roommates, and everyone gets the terrain that everyone else explored.

## Features

- **Zero setup.** Clients on the same LAN find each other automatically.
- **Real-time sharing.** A chunk that one player loads reaches the other PCs a few seconds later.
- **Catch-up.** Each client asks the others for the chunks it is missing, up to 2× your render distance.
- **Client-side only.** Nothing to install on the server. Nothing goes to the server.
- **Safe matching.** Two PCs share chunks only when they run the same Minecraft version in the same world and dimension.
- **Status in F3.** Bobby's line shows `| Hive: Alex ↑45 ↓310`: the peer, the chunks sent to it and the chunks received from it.

## How it works

1. Each client announces itself every 2 seconds with UDP multicast (`239.255.66.77:25570`).
2. When the server sends a chunk, Bobby Hive asks Bobby to save it and sends it to the other PCs over TCP.
3. When a client joins a world, it asks the other PCs for the chunks around it that it does not have yet.

The world key is the game version, the seed hash sent by the server, and the dimension. The server address does not matter: `example.org` and `play.example.org` give the same world.

## Install

Put these in the `mods/` folder of **each** client:

- [Bobby](https://modrinth.com/mod/bobby)
- [Fabric API](https://modrinth.com/mod/fabric-api)
- Bobby Hive (the file for your Minecraft version)

[Mod Menu](https://modrinth.com/mod/modmenu) and [Cloth Config](https://modrinth.com/mod/cloth-config) are optional. Together they add a settings screen.

**Firewall:** each PC must accept UDP port 25570 (discovery) and incoming TCP on a random port. The game log shows the port: `Bobby Hive listens on TCP …`. On Linux with ufw, `sudo ufw allow from 192.168.1.0/24` (change it to your LAN range) is enough.

## Settings

In Mod Menu, or in `config/bobbyhive.properties`:

| Setting | Default | What it does |
|---|---|---|
| `enabled` | `true` | LAN sharing on or off. Bobby works as usual either way. |
| `radiusFactor` | `2` | Request radius, as a multiple of your render distance (1 to 4). |
| `sendRate` | `100` | Maximum chunks per second sent to each PC that asks. Lower it if the game lags. |
| `shareRate` | `100` | Maximum chunks per second shared in real time. |

## Privacy and trust

- Each client announces on the LAN its player name, its TCP port, and its world key.
- Bobby Hive accepts connections only from private, link-local and loopback addresses.
- It trusts the PCs on your LAN. A PC on the LAN can send fake chunks: they change only what you see.

## Limits

- Bobby's dynamic multi-world mode is not supported.
- Two different servers with the same seed hash give the same world key. If two PCs play on those two servers at the same time, their chunks mix.
- Bobby Hive uses internal classes of Bobby 5.2.x. A new Bobby version can break it.
- Map mods such as Xaero's World Map draw received chunks only when you get near them.

## Source and license

Source code and issues: [github.com/sebaplaza/bobby-hive](https://github.com/sebaplaza/bobby-hive)

LGPL-3.0-or-later, like Bobby. Bobby Hive is not affiliated with Bobby or its author.

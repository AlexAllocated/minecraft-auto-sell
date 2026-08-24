# Auto Sell

Auto Sell is a client-only Fabric mod for Minecraft Java 26.2. When enabled, it waits until all 36 main inventory and hotbar slots are occupied, opens an approved server sell menu with `/sell`, shift-clicks the inventory into that menu, and closes it to complete the sale.

It was built for a server whose operators explicitly permit this automation. Check the rules before using it elsewhere.

## Download

Open the [latest release](https://github.com/AlexAllocated/minecraft-auto-sell/releases/latest), expand **Assets**, and download `autosell-1.0.4.jar`. The similarly named sources JAR is for developers and is not needed.

## Install

1. Install Minecraft Java 26.2, [Fabric Loader 0.19.3 or newer](https://fabricmc.net/use/installer/), and a [Fabric API build for Minecraft 26.2](https://modrinth.com/mod/fabric-api).
2. Copy the downloaded `autosell-1.0.4.jar` into the Minecraft `mods` directory.
3. Join the server and press **F6** to enable Auto Sell. Press F6 again to disable it.

The toggle appears under **Options > Controls > Key Binds > Auto Sell**, where it can be rebound. Auto Sell always starts disabled and resets to disabled after disconnecting.

## Behavior and safeguards

- Only the 36 main inventory/hotbar slots are monitored and moved. Armor and offhand are untouched.
- A sale starts when none of those 36 slots are empty. Partially filled stacks still count as occupied.
- The mod only deposits into a standard chest-style screen whose plain title is exactly `Items verkaufen`.
- It never clicks any sell-menu slot, including the green confirmation button.
- It queues no more item moves than the sell menu has empty slots, so the green confirmation button's slot does not cause an extra failed move.
- Item moves are sent one at a time without changing the local inventory optimistically. The next item is not moved until the server advances the menu state, preventing late container corrections from creating invisible or ghost inventory slots.
- The mod rearms after detecting that at least one item moved into the sell window, even if the farm refills every inventory slot before the window closes.
- The screen is closed through Minecraft's normal container-close action only after the final server acknowledgement, followed by a short 500 ms server-settle delay.
- A failed window open, interrupted transfer, or no-progress transfer is recovered automatically after 3 seconds; a window that opens late during that delay is accepted without sending a duplicate command.
- An unacknowledged item move is re-sent after its acknowledgement timeout. These re-sends use the same bounded recovery counter as `/sell` retries.
- After five failed recovery attempts without a successful sale, Auto Sell disables itself and must be enabled manually with F6. This bounds command and click retries.
- If another screen opens, the mod leaves it alone and waits for normal gameplay before retrying.

Try the first run with disposable items while watching the client. The server controls the final transaction behavior.

## Configuration

The mod creates `config/autosell.json` after the game starts:

```json
{
  "windowTitle": "Items verkaufen",
  "screenTimeoutTicks": 100,
  "clickDelayTicks": 3,
  "clickAckTimeoutTicks": 100,
  "closeDelayTicks": 10,
  "postCloseDelayTicks": 10,
  "retryDelayTicks": 60,
  "maxRetries": 5
}
```

These are client game ticks, normally 20 per second; they are not redstone ticks.

| Property | Default | Meaning |
| --- | ---: | --- |
| `windowTitle` | `Items verkaufen` | Exact plain title required before the mod will treat a container as the sell menu. |
| `screenTimeoutTicks` | `100` | Wait up to 5 seconds for `/sell` to open the menu. |
| `clickDelayTicks` | `3` | Minimum 150 ms spacing after a server-acknowledged item move. |
| `clickAckTimeoutTicks` | `100` | Re-send a pending item move if no server menu update arrives within 5 seconds. |
| `closeDelayTicks` | `10` | Wait 500 ms after the final item acknowledgement before closing the sell menu. |
| `postCloseDelayTicks` | `10` | Give the server 500 ms to finish the sale after the menu is confirmed closed. |
| `retryDelayTicks` | `60` | Wait 3 seconds before a recovery attempt. |
| `maxRetries` | `5` | Disable Auto Sell after this many unsuccessful recovery attempts; `0` disables automatic recovery. |

Invalid or non-positive timing values are replaced with safe defaults. Existing config files are rewritten with the current properties on launch; obsolete v1.0.3 retry properties are removed automatically.

## Build

JDK 25 is required. The included Gradle wrapper downloads the rest of the toolchain:

```sh
./gradlew build
```

The installable JAR is written to `build/libs/autosell-1.0.4.jar`.

Pushing a version tag such as `v1.0.0` runs the release workflow. The workflow requires the tag to match `mod_version`, runs the full build and tests, creates a SHA-256 checksum, and publishes both files on a GitHub release.

## License

[MIT](LICENSE)

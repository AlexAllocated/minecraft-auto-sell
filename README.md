# Auto Sell

Auto Sell is a client-only Fabric mod for Minecraft Java 26.2. When enabled, it waits until the main inventory and hotbar are full, opens an approved server sell menu with `/sell`, shift-clicks the inventory into that menu, and closes it to complete the sale. If the client misses an inventory update, Auto Sell uses the sell window to refresh the visible slots. By default it stops after three consecutive refreshes without a deposit.

It was built for a server whose operators explicitly permit this automation. Check the rules before using it elsewhere.

## Download

Open the [latest release](https://github.com/AlexAllocated/minecraft-auto-sell/releases/latest), expand **Assets**, and download `autosell-1.1.2.jar`. The similarly named sources JAR is for developers and is not needed.

## Install

1. Install Minecraft Java 26.2, [Fabric Loader 0.19.3 or newer](https://fabricmc.net/use/installer/), and a [Fabric API build for Minecraft 26.2](https://modrinth.com/mod/fabric-api).
2. Remove the previous Auto Sell JAR, then copy the downloaded `autosell-1.1.2.jar` into the Minecraft `mods` directory.
3. Join the server and press **F6** to enable Auto Sell. Press F6 again to disable it.

The toggle appears under **Options > Controls > Key Binds > Auto Sell**, where it can be rebound. Auto Sell always starts disabled and resets to disabled after disconnecting.

## Refresh settings

Launch Minecraft once after upgrading. Auto Sell adds the new fields to `config/autosell.json` and keeps your existing timing and batch settings. Close Minecraft before editing the file, then start it again.

- `stallCheckTicks` controls the first fallback check. The default is 300 ticks (15 seconds).
- `partialRecheckTicks` controls the wait after a refresh finds fewer than 35 occupied slots. The default is 1,200 ticks (60 seconds).
- `maxFailedRefreshes` stops Auto Sell on the specified number of consecutive refreshes without a deposit. The default is 3. Check your farm and press **F6** to restart.

For example, use `600` and `2400` for the two timers to check after 30 seconds and wait two minutes between empty checks. The existing 35-slot timer (`nearFullResyncTicks`) can still trigger an earlier refresh. Full inventories sell immediately.

A successful deposit followed by closing the window clears the streak. Opening and closing an empty window, changes to the visible slot count, and repeated attempts to close the same window cannot reset it. A refresh that times out counts once even if the menu arrives late. The normal retry limit still applies to technical failures.

## Measuring transfer speed

Start with an empty cursor and only items you intend to sell. Press **F6** at the farm, let it run for a few minutes, then press **F7** while Auto Sell is still enabled. After the first successful transfer, the message shows the number of items deposited, elapsed time, and estimated items per hour since enabling. It includes time waiting for the farm and server. The server determines the final sale proceeds.

At 26 stacks of 64, reaching four million items per hour requires a new sale roughly every 1.50 seconds. The actual rate depends on stack sizes, farm output, and how quickly the server opens and processes the sale. F7 also records the current batch size and rate in the diagnostic log.

## Reporting a problem

Auto Sell writes a dedicated diagnostic history to `logs/autosell-debug.log` inside the active Minecraft installation or launcher instance. It records state transitions, timers, screen titles, inventory and sell-menu item IDs/counts, container state IDs, batch sizes, expected and observed deposits, retries, and a snapshot every 10 seconds while enabled. It does not record chat, coordinates, the player name, or the server address.

When the problem is visible:

1. Before toggling Auto Sell, leaving the server, or restarting Minecraft, press **F7**. This adds an `incident_marker` with a complete current snapshot and copies the exact log path to the clipboard.
2. In the report's file-upload window, paste the copied path into the **File name** box and select **Open**. To inspect it first, paste the same path into Windows File Explorer's address bar.
3. Send `autosell-debug.log` with the report. If requested, also send `autosell-debug-previous.log` from the same folder.

The files are plain text. Attaching them is preferable to pasting a very long message, but the relevant lines can be copied from a text editor if attachment is unavailable. Each file is capped at 4 MiB; the current and immediately previous log keep at most 8 MiB total. A normal Minecraft restart moves the current file to `autosell-debug-previous.log`.

The F7 diagnostic key appears alongside F6 under **Options > Controls > Key Binds > Auto Sell** and can also be rebound.

## Behavior and safeguards

- Only the 36 main inventory/hotbar slots are monitored and moved. Armor and offhand are untouched.
- A sale starts when none of those 36 slots are empty. Partially filled stacks still count as occupied.
- At 35 occupied slots for five seconds, Auto Sell opens the sell menu to refresh the inventory. This also sells a genuine 35-slot load.
- A second check covers invisible stacks even if the count stays below 35 or keeps changing. After 15 seconds of monitoring a nonempty inventory without a sale, Auto Sell opens the sell menu for a fresh count. After the first sale this works even if every slot appears empty. Other screens pause the timer.
- If the refreshed count is below 35, Auto Sell closes the menu without moving anything. It waits a minute before another such check. A full inventory or the normal 35-slot check still takes priority.
- Auto Sell waits for server menu data before choosing stacks. If the same sell window stays open after a close request, the mod retries closing it within the configured retry limit.
- The mod only deposits into a standard chest-style screen whose plain title is exactly `Items verkaufen`.
- The cursor must be empty. Auto Sell only clicks player slots in the same open menu. It reserves the bottom-right confirmation button even if that button loads late.
- Like Shift-double-click, Auto Sell sends a quick move for each eligible stack in the same client tick. It can include different item types in one batch. It queues at most one stack per empty deposit slot.
- The mod leaves local slots unchanged until the server responds. It waits for the expected item count in the deposit slots before continuing. A refilled inventory or a changing button count cannot confirm a batch.
- After the final batch, Auto Sell waits three ticks before closing and three ticks after the screen closes. It can start the next sale immediately after that if the inventory is full again.
- If a batch times out, the mod closes the window with any items deposited and halves the batch size for later sales, down to one stack. It never repeats clicks on potentially refilled slots in the same batch. Toggle Auto Sell off and on to restore the configured size.
- A failed window open, interrupted transfer, or no-progress transfer is recovered automatically after 3 seconds; a window that opens late during that delay is accepted without sending a duplicate command.
- The separate recovery limit allows five retries for technical failures by default. An unsuccessful refresh can also reach the refresh limit first.
- If another screen opens, the mod leaves it alone and waits for normal gameplay before retrying.

Try the first run with disposable items while watching the client. The server controls the final transaction behavior.

## Configuration

The mod creates `config/autosell.json` after the game starts:

```json
{
  "configVersion": 3,
  "windowTitle": "Items verkaufen",
  "screenTimeoutTicks": 100,
  "nearFullResyncTicks": 100,
  "stallCheckTicks": 300,
  "partialRecheckTicks": 1200,
  "maxFailedRefreshes": 3,
  "batchSize": 26,
  "clickDelayTicks": 1,
  "clickAckTimeoutTicks": 100,
  "closeDelayTicks": 3,
  "postCloseDelayTicks": 3,
  "retryDelayTicks": 60,
  "maxRetries": 5
}
```

Timing values use client game ticks, normally 20 per second.

| Property | Default | Meaning |
| --- | ---: | --- |
| `configVersion` | `3` | Internal config schema version used to migrate older defaults. Leave this value unchanged. |
| `windowTitle` | `Items verkaufen` | Exact plain title required before the mod will treat a container as the sell menu. |
| `screenTimeoutTicks` | `100` | Wait up to 5 seconds for `/sell` to open the menu. |
| `nearFullResyncTicks` | `100` | Open `/sell` after exactly 35/36 slots remain occupied for this long (5 seconds) to refresh a possibly invisible slot. |
| `stallCheckTicks` | `300` | First fallback interval in ticks (15 seconds). |
| `partialRecheckTicks` | `1200` | Fallback interval after an unsuccessful refresh (60 seconds). |
| `maxFailedRefreshes` | `3` | Consecutive unsuccessful refreshes before automatic shutdown. |
| `batchSize` | `26` | Maximum stacks per batch, from 1 to 36. Set to 1 for one server-confirmed move at a time. |
| `clickDelayTicks` | `1` | Ticks between confirmation of a batch and the next batch in the same window. |
| `clickAckTimeoutTicks` | `100` | Wait up to 5 seconds for all requested items to appear in the sell menu before reducing the batch size. |
| `closeDelayTicks` | `3` | Wait 150 ms before closing after the last batch or a timeout. |
| `postCloseDelayTicks` | `3` | Wait 150 ms after returning to gameplay before checking inventory again. |
| `retryDelayTicks` | `60` | Wait 3 seconds before a recovery attempt. |
| `maxRetries` | `5` | Number of retries for technical failures. Set to `0` to disable retries. |

The refresh intervals and `maxFailedRefreshes` must be positive whole numbers. Missing values, zero, and negative values revert to their defaults.

## Build

JDK 25 is required. The included Gradle wrapper downloads the rest of the toolchain:

```sh
./gradlew build
```

The installable JAR is written to `build/libs/autosell-1.1.2.jar`.

Pushing a version tag such as `v1.0.0` runs the release workflow. The workflow requires the tag to match `mod_version`, runs the full build and tests, creates a SHA-256 checksum, and publishes both files on a GitHub release.

## License

[MIT](LICENSE)

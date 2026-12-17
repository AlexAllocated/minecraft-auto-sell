package dev.alexallocated.autosell;

public final class AutoSellStateMachine {
	// A late menu can arrive during the retry delay. Each refresh command
	// contributes at most one failure, even when that late menu is empty.
	private enum Refresh { NONE, PENDING, COUNTED }

	public enum Phase {
		DISABLED,
		MONITORING,
		WAITING_FOR_SCREEN,
		WAITING_TO_RETRY,
		TRANSFERRING,
		WAITING_FOR_BATCH,
		CLOSE_DELAY,
		WAITING_FOR_CLOSE,
		WAITING_FOR_REFRESH_CLOSE,
		POST_CLOSE_DELAY
	}

	public enum Action {
		NONE,
		SEND_SELL_COMMAND,
		SEND_SELL_COMMAND_FOR_RESYNC,
		SEND_STALL_CHECK,
		CLOSE_REFRESH_ONLY,
		BEGIN_TRANSFER,
		SEND_BATCH,
		BATCH_ACKNOWLEDGED,
		BATCH_TIMED_OUT,
		CLOSE_SCREEN,
		SCREEN_RETRY_SCHEDULED,
		TRANSFER_RETRY_SCHEDULED,
		REFRESH_LIMIT_REACHED,
		AUTO_DISABLED
	}

	public record Input(
			boolean inWorld,
			boolean normalGameplay,
			InventoryOccupancy inventory,
			boolean matchingSellScreen,
			boolean hasNextBatch,
			boolean transferSucceeded,
			boolean batchAcknowledged
	) {
	}

	private boolean enabled;
	private boolean armed;
	private boolean closeSucceeded;
	private Phase phase = Phase.DISABLED;
	private int ticksRemaining;
	private int retriesUsed;
	private int idleTicks;
	private int peakItems;
	private int failedRefreshes;
	private Refresh refresh = Refresh.NONE;
	private boolean soldThisSession;

	private void resetWatchdog() {
		idleTicks = 0;
		peakItems = -1;
		refresh = Refresh.NONE;
	}

	public boolean toggle() {
		enabled = !enabled;
		armed = enabled;
		closeSucceeded = false;
		resetWatchdog();
		failedRefreshes = 0;
		soldThisSession = false;
		phase = enabled ? Phase.MONITORING : Phase.DISABLED;
		ticksRemaining = 0;
		retriesUsed = 0;
		return enabled;
	}

	public void reset() {
		enabled = false;
		armed = false;
		closeSucceeded = false;
		resetWatchdog();
		failedRefreshes = 0;
		soldThisSession = false;
		phase = Phase.DISABLED;
		ticksRemaining = 0;
		retriesUsed = 0;
	}

	public boolean isEnabled() {
		return enabled;
	}

	public Phase phase() {
		return phase;
	}

	public int retriesUsed() {
		return retriesUsed;
	}

	public int failedRefreshes() {
		return failedRefreshes;
	}

	public boolean isArmed() {
		return armed;
	}

	public int ticksRemaining() {
		return ticksRemaining;
	}

	public int idleTicks() {
		return idleTicks;
	}

	public int peakItems() {
		return peakItems;
	}

	public Action tick(Input input, AutoSellSettings settings) {
		if (!enabled) {
			return Action.NONE;
		}

		if (!input.inWorld()) {
			reset();
			return Action.NONE;
		}

		return switch (phase) {
			case DISABLED -> Action.NONE;
			case MONITORING -> monitor(input, settings);
			case WAITING_FOR_SCREEN -> waitForScreen(input, settings);
			case WAITING_TO_RETRY -> waitToRetry(input, settings);
			case TRANSFERRING -> transfer(input, settings);
			case WAITING_FOR_BATCH -> waitForBatch(input, settings);
			case CLOSE_DELAY -> waitToClose(input, settings);
			case WAITING_FOR_CLOSE -> waitForClose(input, settings);
			case WAITING_FOR_REFRESH_CLOSE -> waitForRefreshClose(input, settings);
			case POST_CLOSE_DELAY -> waitAfterClose(input, settings);
		};
	}

	private Action monitor(Input input, AutoSellSettings settings) {
		if (!input.normalGameplay()) {
			return Action.NONE;
		}
		InventoryOccupancy inventory = input.inventory();
		if (inventory.isFull()) {
			if (armed) {
				armed = false;
				startWaitingForScreen(settings, false);
				return Action.SEND_SELL_COMMAND;
			}
			return Action.NONE;
		}

		armed = true;
		retriesUsed = 0;
		// An empty view can also be stale after a sale. Never start checking
		// an empty inventory just because the player enabled the mod.
		if (!soldThisSession && inventory.totalItems() == 0) {
			return Action.NONE;
		}

		// Include pickups into existing stacks. A stack disappearing and
		// reappearing, or splitting one, must not keep postponing recovery.
		if (peakItems < 0) {
			peakItems = inventory.totalItems();
		} else if (inventory.totalItems() > peakItems) {
			peakItems = inventory.totalItems();
			idleTicks = 0;
			return Action.NONE;
		}

		idleTicks++;
		boolean nearFull = inventory.isAtLeastNearFull() && idleTicks >= settings.nearFullResyncTicks();
		int checkAfterTicks = failedRefreshes == 0 ? settings.stallCheckTicks() : settings.partialRecheckTicks();
		if (nearFull || idleTicks >= checkAfterTicks) {
			armed = false;
			startWaitingForScreen(settings, true);
			return nearFull ? Action.SEND_SELL_COMMAND_FOR_RESYNC : Action.SEND_STALL_CHECK;
		}
		return Action.NONE;
	}

	private Action acceptScreen(Input input, AutoSellSettings settings) {
		if (refresh != Refresh.NONE && !input.inventory().isAtLeastNearFull()) {
			// A refresh must not turn a genuinely partial inventory into a sale.
			closeSucceeded = false;
			phase = Phase.WAITING_FOR_REFRESH_CLOSE;
			ticksRemaining = settings.screenTimeoutTicks();
			return Action.CLOSE_REFRESH_ONLY;
		}
		return beginTransfer();
	}

	private Action waitForRefreshClose(Input input, AutoSellSettings settings) {
		if (input.normalGameplay()) {
			if (recordFailedRefresh(settings)) {
				return Action.REFRESH_LIMIT_REACHED;
			}
			resetWatchdog();
			retriesUsed = 0;
			armed = true;
			phase = Phase.POST_CLOSE_DELAY;
			ticksRemaining = settings.postCloseDelayTicks();
		} else if (input.matchingSellScreen() && --ticksRemaining <= 0) {
			if (!claimRetry(settings)) {
				return Action.AUTO_DISABLED;
			}
			ticksRemaining = settings.screenTimeoutTicks();
			return Action.CLOSE_REFRESH_ONLY;
		}
		return Action.NONE;
	}

	private Action waitForScreen(Input input, AutoSellSettings settings) {
		if (input.matchingSellScreen()) {
			return acceptScreen(input, settings);
		}

		ticksRemaining--;
		if (ticksRemaining <= 0) {
			return scheduleRetry(Action.SCREEN_RETRY_SCHEDULED, settings);
		}

		return Action.NONE;
	}

	private Action waitToRetry(Input input, AutoSellSettings settings) {
		if (input.matchingSellScreen()) {
			return acceptScreen(input, settings);
		}

		// If an ordinary sale lost its full inventory, resume monitoring.
		// A partial load must first go idle before we start a refresh.
		if (refresh == Refresh.NONE && !input.inventory().isFull()) {
			retriesUsed = 0;
			armed = true;
			resetWatchdog();
			phase = Phase.MONITORING;
			return Action.NONE;
		}

		if (ticksRemaining > 0) {
			ticksRemaining--;
		}

		if (ticksRemaining <= 0 && input.normalGameplay()) {
			startWaitingForScreen(settings, refresh != Refresh.NONE);
			return Action.SEND_SELL_COMMAND;
		}

		return Action.NONE;
	}

	private Action transfer(Input input, AutoSellSettings settings) {
		if (!input.matchingSellScreen()) {
			return scheduleRetry(Action.TRANSFER_RETRY_SCHEDULED, settings);
		}

		if (ticksRemaining > 0) {
			ticksRemaining--;
			return Action.NONE;
		}

		if (input.hasNextBatch()) {
			phase = Phase.WAITING_FOR_BATCH;
			ticksRemaining = settings.clickAckTimeoutTicks();
			return Action.SEND_BATCH;
		}

		phase = Phase.CLOSE_DELAY;
		ticksRemaining = settings.closeDelayTicks();
		return Action.NONE;
	}

	private Action waitForBatch(Input input, AutoSellSettings settings) {
		if (!input.matchingSellScreen()) {
			return scheduleRetry(Action.TRANSFER_RETRY_SCHEDULED, settings);
		}

		if (input.batchAcknowledged()) {
			if (input.hasNextBatch()) {
				phase = Phase.TRANSFERRING;
				ticksRemaining = settings.clickDelayTicks() - 1;
			} else {
				phase = Phase.CLOSE_DELAY;
				ticksRemaining = settings.closeDelayTicks();
			}
			return Action.BATCH_ACKNOWLEDGED;
		}

		if (--ticksRemaining <= 0) {
			// A refilled slot could now contain a different stack. Never replay
			// a stale batch. A sale with zero deposits uses the bounded retry path.
			phase = Phase.CLOSE_DELAY;
			ticksRemaining = settings.closeDelayTicks();
			return Action.BATCH_TIMED_OUT;
		}

		return Action.NONE;
	}

	private Action waitToClose(Input input, AutoSellSettings settings) {
		if (!input.matchingSellScreen()) {
			return scheduleRetry(Action.TRANSFER_RETRY_SCHEDULED, settings);
		}

		ticksRemaining--;
		if (ticksRemaining <= 0) {
			closeSucceeded = input.transferSucceeded();
			phase = Phase.WAITING_FOR_CLOSE;
			ticksRemaining = settings.screenTimeoutTicks();
			return Action.CLOSE_SCREEN;
		}

		return Action.NONE;
	}

	private Action waitForClose(Input input, AutoSellSettings settings) {
		if (input.matchingSellScreen() && --ticksRemaining <= 0) {
			if (!claimRetry(settings)) {
				return Action.AUTO_DISABLED;
			}
			closeSucceeded |= input.transferSucceeded();
			ticksRemaining = settings.screenTimeoutTicks();
			return Action.CLOSE_SCREEN;
		}
		if (!input.normalGameplay()) {
			return Action.NONE;
		}

		if (!closeSucceeded) {
			return scheduleRetry(Action.TRANSFER_RETRY_SCHEDULED, settings);
		}

		retriesUsed = 0;
		failedRefreshes = 0;
		soldThisSession = true;
		resetWatchdog();
		phase = Phase.POST_CLOSE_DELAY;
		ticksRemaining = settings.postCloseDelayTicks();
		return Action.NONE;
	}

	private Action waitAfterClose(Input input, AutoSellSettings settings) {
		if (input.matchingSellScreen() && closeSucceeded) {
			return beginTransfer();
		}

		if (!input.normalGameplay()) {
			return Action.NONE;
		}

		ticksRemaining--;
		if (ticksRemaining <= 0) {
			armed = true;
			phase = Phase.MONITORING;
			return monitor(input, settings);
		}

		return Action.NONE;
	}

	private Action beginTransfer() {
		phase = Phase.TRANSFERRING;
		ticksRemaining = 0;
		return Action.BEGIN_TRANSFER;
	}

	private void startWaitingForScreen(AutoSellSettings settings, boolean isRefresh) {
		refresh = isRefresh ? Refresh.PENDING : Refresh.NONE;
		phase = Phase.WAITING_FOR_SCREEN;
		ticksRemaining = settings.screenTimeoutTicks();
	}

	private boolean recordFailedRefresh(AutoSellSettings settings) {
		if (refresh != Refresh.PENDING) {
			return false;
		}
		refresh = Refresh.COUNTED;
		if (++failedRefreshes < settings.maxFailedRefreshes()) {
			return false;
		}
		disableAutomatically();
		return true;
	}

	private Action scheduleRetry(Action action, AutoSellSettings settings) {
		if (recordFailedRefresh(settings)) {
			return Action.REFRESH_LIMIT_REACHED;
		}
		if (!claimRetry(settings)) {
			return Action.AUTO_DISABLED;
		}

		armed = false;
		phase = Phase.WAITING_TO_RETRY;
		ticksRemaining = settings.retryDelayTicks();
		return action;
	}

	private boolean claimRetry(AutoSellSettings settings) {
		if (retriesUsed >= settings.maxRetries()) {
			disableAutomatically();
			return false;
		}

		retriesUsed++;
		return true;
	}

	private void disableAutomatically() {
		enabled = false;
		armed = false;
		phase = Phase.DISABLED;
		ticksRemaining = 0;
	}
}

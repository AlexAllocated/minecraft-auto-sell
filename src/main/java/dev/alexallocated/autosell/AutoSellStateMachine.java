package dev.alexallocated.autosell;

public final class AutoSellStateMachine {
	public enum Phase {
		DISABLED,
		MONITORING,
		WAITING_FOR_SCREEN,
		WAITING_TO_RETRY,
		TRANSFERRING,
		WAITING_FOR_CLICK_ACK,
		CLOSE_DELAY,
		WAITING_FOR_CLOSE,
		POST_CLOSE_DELAY
	}

	public enum Action {
		NONE,
		SEND_SELL_COMMAND,
		SEND_SELL_COMMAND_FOR_RESYNC,
		BEGIN_TRANSFER,
		MOVE_NEXT_SLOT,
		CLICK_ACKNOWLEDGED,
		RETRY_PENDING_SLOT,
		CLOSE_SCREEN,
		SCREEN_RETRY_SCHEDULED,
		TRANSFER_RETRY_SCHEDULED,
		AUTO_DISABLED
	}

	public record Input(
			boolean inWorld,
			boolean normalGameplay,
			boolean inventoryFull,
			int occupiedInventorySlots,
			boolean matchingSellScreen,
			boolean hasQueuedSlot,
			boolean transferSucceeded,
			boolean clickAcknowledged
	) {
	}

	private boolean enabled;
	private boolean armed;
	private boolean closeSucceeded;
	private Phase phase = Phase.DISABLED;
	private int ticksRemaining;
	private int retriesUsed;
	private int nearFullTicks;

	public boolean toggle() {
		enabled = !enabled;
		armed = enabled;
		closeSucceeded = false;
		phase = enabled ? Phase.MONITORING : Phase.DISABLED;
		ticksRemaining = 0;
		retriesUsed = 0;
		nearFullTicks = 0;
		return enabled;
	}

	public void reset() {
		enabled = false;
		armed = false;
		closeSucceeded = false;
		phase = Phase.DISABLED;
		ticksRemaining = 0;
		retriesUsed = 0;
		nearFullTicks = 0;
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

	public boolean isArmed() {
		return armed;
	}

	public int ticksRemaining() {
		return ticksRemaining;
	}

	public int nearFullTicks() {
		return nearFullTicks;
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
			case WAITING_FOR_CLICK_ACK -> waitForClickAcknowledgement(input, settings);
			case CLOSE_DELAY -> waitToClose(input, settings);
			case WAITING_FOR_CLOSE -> waitForClose(input, settings);
			case POST_CLOSE_DELAY -> waitAfterClose(input, settings);
		};
	}

	private Action monitor(Input input, AutoSellSettings settings) {
		if (input.inventoryFull()) {
			nearFullTicks = 0;
			if (armed && input.normalGameplay()) {
				armed = false;
				startWaitingForScreen(settings);
				return Action.SEND_SELL_COMMAND;
			}

			return Action.NONE;
		}

		if (!isNearFull(input)) {
			armed = true;
			retriesUsed = 0;
			nearFullTicks = 0;
			return Action.NONE;
		}

		armed = true;
		retriesUsed = 0;
		if (!input.normalGameplay()) {
			return Action.NONE;
		}

		nearFullTicks++;
		if (nearFullTicks >= settings.nearFullResyncTicks()) {
			armed = false;
			nearFullTicks = 0;
			startWaitingForScreen(settings);
			return Action.SEND_SELL_COMMAND_FOR_RESYNC;
		}

		return Action.NONE;
	}

	private Action waitForScreen(Input input, AutoSellSettings settings) {
		if (input.matchingSellScreen()) {
			return beginTransfer();
		}

		ticksRemaining--;
		if (ticksRemaining <= 0) {
			return scheduleRetry(Action.SCREEN_RETRY_SCHEDULED, settings);
		}

		return Action.NONE;
	}

	private Action waitToRetry(Input input, AutoSellSettings settings) {
		if (input.matchingSellScreen()) {
			return beginTransfer();
		}

		if (!input.inventoryFull() && !isNearFull(input)) {
			retriesUsed = 0;
			armed = true;
			nearFullTicks = 0;
			phase = Phase.MONITORING;
			return Action.NONE;
		}

		if (ticksRemaining > 0) {
			ticksRemaining--;
		}

		if (ticksRemaining <= 0 && input.normalGameplay()) {
			startWaitingForScreen(settings);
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

		if (input.hasQueuedSlot()) {
			phase = Phase.WAITING_FOR_CLICK_ACK;
			ticksRemaining = settings.clickAckTimeoutTicks();
			return Action.MOVE_NEXT_SLOT;
		}

		phase = Phase.CLOSE_DELAY;
		ticksRemaining = settings.closeDelayTicks();
		return Action.NONE;
	}

	private Action waitForClickAcknowledgement(Input input, AutoSellSettings settings) {
		if (!input.matchingSellScreen()) {
			return scheduleRetry(Action.TRANSFER_RETRY_SCHEDULED, settings);
		}

		if (input.clickAcknowledged()) {
			phase = Phase.TRANSFERRING;
			ticksRemaining = settings.clickDelayTicks() - 1;
			return Action.CLICK_ACKNOWLEDGED;
		}

		ticksRemaining--;
		if (ticksRemaining <= 0) {
			if (!claimRetry(settings)) {
				return Action.AUTO_DISABLED;
			}

			ticksRemaining = settings.clickAckTimeoutTicks();
			return Action.RETRY_PENDING_SLOT;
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
			return Action.CLOSE_SCREEN;
		}

		return Action.NONE;
	}

	private Action waitForClose(Input input, AutoSellSettings settings) {
		if (input.matchingSellScreen() || !input.normalGameplay()) {
			return Action.NONE;
		}

		if (!closeSucceeded) {
			return scheduleRetry(Action.TRANSFER_RETRY_SCHEDULED, settings);
		}

		retriesUsed = 0;
		phase = Phase.POST_CLOSE_DELAY;
		ticksRemaining = settings.postCloseDelayTicks();
		return Action.NONE;
	}

	private Action waitAfterClose(Input input, AutoSellSettings settings) {
		if (input.matchingSellScreen()) {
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

	private void startWaitingForScreen(AutoSellSettings settings) {
		phase = Phase.WAITING_FOR_SCREEN;
		ticksRemaining = settings.screenTimeoutTicks();
	}

	private Action scheduleRetry(Action action, AutoSellSettings settings) {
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
		nearFullTicks = 0;
	}

	private boolean isNearFull(Input input) {
		return input.occupiedInventorySlots() == InventoryOccupancy.MAIN_INVENTORY_SIZE - 1;
	}
}

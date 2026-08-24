package dev.alexallocated.autosell;

public final class AutoSellStateMachine {
	public enum Phase {
		DISABLED,
		MONITORING,
		WAITING_FOR_SCREEN,
		WAITING_TO_RETRY,
		TRANSFERRING,
		CLOSE_DELAY,
		POST_SALE_DELAY
	}

	public enum Action {
		NONE,
		SEND_SELL_COMMAND,
		BEGIN_TRANSFER,
		MOVE_NEXT_SLOT,
		CLOSE_SCREEN,
		SCREEN_TIMEOUT,
		SCREEN_RETRY_SCHEDULED,
		TRANSFER_INTERRUPTED
	}

	public record Input(
			boolean inWorld,
			boolean normalGameplay,
			boolean inventoryFull,
			boolean matchingSellScreen,
			boolean hasQueuedSlot,
			boolean transferSucceeded
	) {
	}

	private boolean enabled;
	private boolean armed;
	private Phase phase = Phase.DISABLED;
	private int ticksRemaining;
	private int screenOpenRetriesRemaining;

	public boolean toggle() {
		enabled = !enabled;
		armed = enabled;
		phase = enabled ? Phase.MONITORING : Phase.DISABLED;
		ticksRemaining = 0;
		screenOpenRetriesRemaining = 0;
		return enabled;
	}

	public void reset() {
		enabled = false;
		armed = false;
		phase = Phase.DISABLED;
		ticksRemaining = 0;
		screenOpenRetriesRemaining = 0;
	}

	public boolean isEnabled() {
		return enabled;
	}

	public Phase phase() {
		return phase;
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
			case CLOSE_DELAY -> waitToClose(input, settings);
			case POST_SALE_DELAY -> waitAfterSale();
		};
	}

	private Action monitor(Input input, AutoSellSettings settings) {
		if (!input.inventoryFull()) {
			armed = true;
			return Action.NONE;
		}

		if (armed && input.normalGameplay()) {
			armed = false;
			screenOpenRetriesRemaining = settings.maxScreenOpenRetries();
			startWaitingForScreen(settings);
			return Action.SEND_SELL_COMMAND;
		}

		return Action.NONE;
	}

	private Action waitForScreen(Input input, AutoSellSettings settings) {
		if (input.matchingSellScreen()) {
			return beginTransfer();
		}

		ticksRemaining--;
		if (ticksRemaining <= 0) {
			if (screenOpenRetriesRemaining > 0) {
				screenOpenRetriesRemaining--;
				phase = Phase.WAITING_TO_RETRY;
				ticksRemaining = settings.screenRetryDelayTicks();
				return Action.SCREEN_RETRY_SCHEDULED;
			}

			phase = Phase.MONITORING;
			return Action.SCREEN_TIMEOUT;
		}

		return Action.NONE;
	}

	private Action waitToRetry(Input input, AutoSellSettings settings) {
		if (input.matchingSellScreen()) {
			return beginTransfer();
		}

		if (!input.inventoryFull()) {
			armed = true;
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
			finishInterruptedTransfer(input, settings);
			return Action.TRANSFER_INTERRUPTED;
		}

		if (ticksRemaining > 0) {
			ticksRemaining--;
			return Action.NONE;
		}

		if (input.hasQueuedSlot()) {
			ticksRemaining = settings.clickDelayTicks() - 1;
			return Action.MOVE_NEXT_SLOT;
		}

		phase = Phase.CLOSE_DELAY;
		ticksRemaining = settings.closeDelayTicks();
		return Action.NONE;
	}

	private Action waitToClose(Input input, AutoSellSettings settings) {
		if (!input.matchingSellScreen()) {
			finishInterruptedTransfer(input, settings);
			return Action.TRANSFER_INTERRUPTED;
		}

		ticksRemaining--;
		if (ticksRemaining <= 0) {
			if (input.transferSucceeded()) {
				startPostSaleDelay(settings);
			} else {
				phase = Phase.MONITORING;
			}
			return Action.CLOSE_SCREEN;
		}

		return Action.NONE;
	}

	private Action waitAfterSale() {
		ticksRemaining--;
		if (ticksRemaining <= 0) {
			armed = true;
			phase = Phase.MONITORING;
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

	private void startPostSaleDelay(AutoSellSettings settings) {
		armed = false;
		phase = Phase.POST_SALE_DELAY;
		ticksRemaining = settings.postSaleDelayTicks();
	}

	private void finishInterruptedTransfer(Input input, AutoSellSettings settings) {
		if (input.transferSucceeded()) {
			startPostSaleDelay(settings);
		} else {
			phase = Phase.MONITORING;
		}
	}
}

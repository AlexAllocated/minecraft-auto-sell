package dev.alexallocated.autosell;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static dev.alexallocated.autosell.AutoSellStateMachine.Action.AUTO_DISABLED;
import static dev.alexallocated.autosell.AutoSellStateMachine.Action.BEGIN_TRANSFER;
import static dev.alexallocated.autosell.AutoSellStateMachine.Action.BATCH_ACKNOWLEDGED;
import static dev.alexallocated.autosell.AutoSellStateMachine.Action.CLOSE_REFRESH_ONLY;
import static dev.alexallocated.autosell.AutoSellStateMachine.Action.CLOSE_SCREEN;
import static dev.alexallocated.autosell.AutoSellStateMachine.Action.SEND_STALL_CHECK;
import static dev.alexallocated.autosell.AutoSellStateMachine.Action.SEND_BATCH;
import static dev.alexallocated.autosell.AutoSellStateMachine.Action.NONE;
import static dev.alexallocated.autosell.AutoSellStateMachine.Action.BATCH_TIMED_OUT;
import static dev.alexallocated.autosell.AutoSellStateMachine.Action.SCREEN_RETRY_SCHEDULED;
import static dev.alexallocated.autosell.AutoSellStateMachine.Action.SEND_SELL_COMMAND;
import static dev.alexallocated.autosell.AutoSellStateMachine.Action.SEND_SELL_COMMAND_FOR_RESYNC;
import static dev.alexallocated.autosell.AutoSellStateMachine.Action.TRANSFER_RETRY_SCHEDULED;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AutoSellStateMachineTest {
	private static final AutoSellSettings SETTINGS = AutoSellSettings.defaults();
	private AutoSellStateMachine machine;

	@BeforeEach
	void setUp() {
		machine = new AutoSellStateMachine();
	}

	@Test
	void enablingWhileFullStartsOneSaleAttempt() {
		assertTrue(machine.toggle());
		assertEquals(SEND_SELL_COMMAND, machine.tick(input(true, true, true, false, false), SETTINGS));
		assertEquals(AutoSellStateMachine.Phase.WAITING_FOR_SCREEN, machine.phase());
	}

	@Test
	void waitsForNormalGameplayBeforeSendingCommand() {
		machine.toggle();

		assertEquals(NONE, machine.tick(input(true, false, true, false, false), SETTINGS));
		assertEquals(SEND_SELL_COMMAND, machine.tick(input(true, true, true, false, false), SETTINGS));
	}

	@Test
	void waitsForTheEntireBatchBeforeSendingAnother() {
		startTransfer(SETTINGS);

		assertEquals(SEND_BATCH, machine.tick(input(true, false, true, true, true), SETTINGS));
		assertEquals(AutoSellStateMachine.Phase.WAITING_FOR_BATCH, machine.phase());
		assertEquals(NONE, machine.tick(input(true, false, true, true, true, false, false), SETTINGS));
		assertEquals(BATCH_ACKNOWLEDGED, machine.tick(input(true, false, true, true, true), SETTINGS));
		assertEquals(SEND_BATCH, machine.tick(input(true, false, true, true, true), SETTINGS));
	}

	@Test
	void nearFullInventoryTriggersServerResyncAfterConfiguredDwell() {
		AutoSellSettings settings = settings(100, 3, 1, 100, 10, 10, 60, 5);
		machine.toggle();

		assertEquals(NONE, machine.tick(inputWithOccupied(true, true, 35, false, false), settings));
		assertEquals(NONE, machine.tick(inputWithOccupied(true, true, 35, false, false), settings));
		assertEquals(SEND_SELL_COMMAND_FOR_RESYNC,
				machine.tick(inputWithOccupied(true, true, 35, false, false), settings));
		assertEquals(AutoSellStateMachine.Phase.WAITING_FOR_SCREEN, machine.phase());
	}

	@Test
	void fillingNewSlotsRestartsTheIdleTimer() {
		AutoSellSettings settings = settings(100, 2, 1, 100, 10, 10, 60, 5);
		machine.toggle();

		assertEquals(NONE, machine.tick(inputWithOccupied(true, true, 33, false, false), settings));
		assertEquals(NONE, machine.tick(inputWithOccupied(true, true, 34, false, false), settings));
		assertEquals(NONE, machine.tick(inputWithOccupied(true, true, 35, false, false), settings));
		assertEquals(NONE, machine.tick(inputWithOccupied(true, true, 35, false, false), settings));
		assertEquals(SEND_SELL_COMMAND_FOR_RESYNC,
				machine.tick(inputWithOccupied(true, true, 35, false, false), settings));
	}

	@Test
	void nearFullScreenFailureKeepsItsBoundedRetry() {
		AutoSellSettings settings = settings(2, 1, 1, 100, 10, 10, 2, 5);
		machine.toggle();
		assertEquals(SEND_SELL_COMMAND_FOR_RESYNC,
				machine.tick(inputWithOccupied(true, true, 35, false, false), settings));

		assertEquals(NONE, machine.tick(inputWithOccupied(true, true, 35, false, false), settings));
		assertEquals(SCREEN_RETRY_SCHEDULED,
				machine.tick(inputWithOccupied(true, true, 35, false, false), settings));
		assertEquals(NONE, machine.tick(inputWithOccupied(true, true, 35, false, false), settings));
		assertEquals(SEND_SELL_COMMAND,
				machine.tick(inputWithOccupied(true, true, 35, false, false), settings));
	}

	@Test
	void watchdogStillFiresWhenStacksKeepDisappearingAndReappearing() {
		machine.toggle();
		for (int i = 1; i < SETTINGS.stallCheckTicks(); i++) {
			assertEquals(NONE, machine.tick(inputWithOccupied(true, true, 31 + i % 2, false, false), SETTINGS));
		}
		assertEquals(SEND_STALL_CHECK, machine.tick(inputWithOccupied(true, true, 32, false, false), SETTINGS));
		assertEquals(NONE, machine.tick(inputWithOccupied(true, false, 32, false, false), SETTINGS));
		assertEquals(BEGIN_TRANSFER, machine.tick(inputWithOccupied(true, false, 36, true, false), SETTINGS));
		assertEquals(SEND_BATCH, machine.tick(inputWithOccupied(true, false, 36, true, true), SETTINGS));
	}

	@Test
	void genuinePartialInventoryIsLeftAloneAndRechecksBackOff() {
		machine.toggle();
		var partial = inputWithOccupied(true, true, 32, false, false);
		for (int i = 1; i < SETTINGS.stallCheckTicks(); i++) {
			assertEquals(NONE, machine.tick(partial, SETTINGS));
		}
		assertEquals(SEND_STALL_CHECK, machine.tick(partial, SETTINGS));
		assertEquals(CLOSE_REFRESH_ONLY, machine.tick(inputWithOccupied(true, false, 32, true, true), SETTINGS));
		assertEquals(NONE, machine.tick(partial, SETTINGS));
		for (int i = 1; i < SETTINGS.postCloseDelayTicks() + SETTINGS.partialRecheckTicks() - 1; i++) {
			assertEquals(NONE, machine.tick(partial, SETTINGS));
		}
		assertEquals(SEND_STALL_CHECK, machine.tick(partial, SETTINGS));
		assertEquals(0, machine.retriesUsed());
	}

	@Test
	void watchdogNeverActsInOtherScreensOrOnAnInitiallyEmptyInventory() {
		machine.toggle();
		for (int i = 0; i < 2000; i++) {
			assertEquals(NONE, machine.tick(inputWithOccupied(true, true, 0, false, false), SETTINGS));
			assertEquals(NONE, machine.tick(inputWithOccupied(true, false, 34, false, false), SETTINGS));
		}
		assertEquals(0, machine.idleTicks());
	}

	@Test
	void watchdogSurvivesThirtyMinutesOfSalesThenAnEntirelyStaleInventory() {
		startTransfer(SETTINGS);
		var open = input(true, false, true, true, false, true);
		var full = input(true, true, true, false, false);
		var empty = inputWithOccupied(true, true, 0, false, false);
		int sales = 0;
		for (int i = 0; i < 36_000 || machine.phase() != AutoSellStateMachine.Phase.POST_CLOSE_DELAY; i++) {
			assertTrue(i < 36_100);
			var frame = switch (machine.phase()) {
				case WAITING_FOR_SCREEN, WAITING_FOR_BATCH, CLOSE_DELAY -> open;
				case TRANSFERRING -> input(true, false, true, true, true);
				default -> full;
			};
			var action = machine.tick(frame, SETTINGS);
			if (action == CLOSE_SCREEN) sales++;
			assertTrue(machine.isEnabled());
		}
		assertTrue(sales > 2000);
		int remaining = machine.ticksRemaining() + SETTINGS.stallCheckTicks() - 1;
		for (int i = 1; i < remaining; i++) {
			assertEquals(NONE, machine.tick(empty, SETTINGS));
		}
		assertEquals(SEND_STALL_CHECK, machine.tick(empty, SETTINGS));
		assertEquals(BEGIN_TRANSFER, machine.tick(open, SETTINGS));
	}

	@Test
	void retriesForAnUnansweredWatchdogCheckRemainBounded() {
		var settings = settings(1, 1, 100, 1, 2, 1, 1);
		machine.toggle();
		var partial = inputWithOccupied(true, true, 31, false, false);
		for (int i = 1; i < SETTINGS.stallCheckTicks(); i++) {
			machine.tick(partial, settings);
		}
		assertEquals(SEND_STALL_CHECK, machine.tick(partial, settings));
		assertEquals(SCREEN_RETRY_SCHEDULED, machine.tick(partial, settings));
		assertEquals(SEND_SELL_COMMAND, machine.tick(partial, settings));
		assertEquals(AUTO_DISABLED, machine.tick(partial, settings));
		assertFalse(machine.isEnabled());
	}

	@Test
	void partialBatchTimesOutAndClosesWithoutReplayingRefilledSlots() {
		AutoSellSettings settings = settings(100, 1, 2, 1, 1, 3, 2);
		startTransfer(settings);
		assertEquals(SEND_BATCH, machine.tick(input(true, false, true, true, true), settings));
		var partial = input(true, false, true, true, true, true, false);
		assertEquals(NONE, machine.tick(partial, settings));
		assertEquals(BATCH_TIMED_OUT, machine.tick(partial, settings));
		assertEquals(CLOSE_SCREEN, machine.tick(partial, settings));
		assertEquals(NONE, machine.tick(input(true, true, true, false, false), settings));
		assertEquals(SEND_SELL_COMMAND, machine.tick(input(true, true, true, false, false), settings));
	}

	@Test
	void unconfirmedBatchWithNoDepositsStillHonorsRetryLimit() {
		AutoSellSettings settings = settings(100, 1, 1, 1, 1, 1, 1);
		startTransfer(settings);
		var empty = input(true, false, true, true, true, false, false);
		var closed = input(true, true, true, false, false);
		for (int attempt = 0; attempt < 2; attempt++) {
			assertEquals(SEND_BATCH, machine.tick(empty, settings));
			assertEquals(BATCH_TIMED_OUT, machine.tick(empty, settings));
			assertEquals(CLOSE_SCREEN, machine.tick(empty, settings));
			if (attempt == 0) {
				assertEquals(TRANSFER_RETRY_SCHEDULED, machine.tick(closed, settings));
				assertEquals(SEND_SELL_COMMAND, machine.tick(closed, settings));
				assertEquals(BEGIN_TRANSFER, machine.tick(empty, settings));
			}
		}
		assertEquals(AUTO_DISABLED, machine.tick(closed, settings));
		assertFalse(machine.isEnabled());
	}

	@Test
	void waitsConfiguredDelayBeforeClosing() {
		AutoSellSettings settings = settings(100, 1, 100, 2, 10, 60, 5);
		startTransfer(settings);

		assertEquals(NONE, machine.tick(input(true, false, true, true, false), settings));
		assertEquals(NONE, machine.tick(input(true, false, true, true, false), settings));
		assertEquals(CLOSE_SCREEN, machine.tick(input(true, false, true, true, false, true), settings));
	}

	@Test
	void successfulSaleResumesAfterCloseIsConfirmedAndShortSettleDelayPasses() {
		AutoSellSettings settings = settings(100, 1, 100, 1, 2, 60, 5);
		startTransfer(settings);
		machine.tick(input(true, false, true, true, false), settings);

		assertEquals(CLOSE_SCREEN, machine.tick(input(true, false, true, true, false, true), settings));
		assertEquals(AutoSellStateMachine.Phase.WAITING_FOR_CLOSE, machine.phase());
		assertEquals(NONE, machine.tick(input(true, false, true, true, false), settings));
		assertEquals(NONE, machine.tick(input(true, false, true, false, false), settings));
		assertEquals(NONE, machine.tick(input(true, true, true, false, false), settings));
		assertEquals(NONE, machine.tick(input(true, true, true, false, false), settings));
		assertEquals(SEND_SELL_COMMAND, machine.tick(input(true, true, true, false, false), settings));
	}

	@Test
	void aStuckWindowGetsBoundedCloseRetriesWithoutSendingAnyMoreMoves() {
		var settings = settings(2, 1, 100, 1, 2, 3, 1);
		startTransfer(settings);
		var open = input(true, false, true, true, false, true);
		assertEquals(NONE, machine.tick(open, settings));
		assertEquals(CLOSE_SCREEN, machine.tick(open, settings));
		for (int i = 0; i < 5; i++) {
			assertEquals(NONE, machine.tick(input(true, false, true, false, false), settings));
		}
		assertEquals(NONE, machine.tick(open, settings));
		assertEquals(CLOSE_SCREEN, machine.tick(open, settings));
		assertEquals(NONE, machine.tick(open, settings));
		assertEquals(AUTO_DISABLED, machine.tick(open, settings));
	}

	@Test
	void saleWithNoProgressClosesThenRetries() {
		AutoSellSettings settings = settings(100, 1, 100, 1, 2, 2, 2);
		startTransfer(settings);
		machine.tick(input(true, false, true, true, false), settings);
		assertEquals(CLOSE_SCREEN, machine.tick(input(true, false, true, true, false, false), settings));

		assertEquals(TRANSFER_RETRY_SCHEDULED, machine.tick(input(true, true, true, false, false), settings));
		assertEquals(1, machine.retriesUsed());
		assertEquals(NONE, machine.tick(input(true, true, true, false, false), settings));
		assertEquals(SEND_SELL_COMMAND, machine.tick(input(true, true, true, false, false), settings));
	}

	@Test
	void interruptedTransferSchedulesRetryAndLeavesOtherScreenAlone() {
		AutoSellSettings settings = settings(100, 1, 100, 1, 2, 1, 2);
		startTransfer(settings);

		assertEquals(TRANSFER_RETRY_SCHEDULED, machine.tick(input(true, false, true, false, true), settings));
		assertEquals(NONE, machine.tick(input(true, false, true, false, false), settings));
		assertEquals(SEND_SELL_COMMAND, machine.tick(input(true, true, true, false, false), settings));
	}

	@Test
	void repeatedScreenFailuresDisableAutomationAfterConfiguredRetries() {
		AutoSellSettings settings = settings(2, 1, 100, 1, 2, 1, 2);
		machine.toggle();
		assertEquals(SEND_SELL_COMMAND, machine.tick(input(true, true, true, false, false), settings));

		assertEquals(NONE, machine.tick(input(true, true, true, false, false), settings));
		assertEquals(SCREEN_RETRY_SCHEDULED, machine.tick(input(true, true, true, false, false), settings));
		assertEquals(SEND_SELL_COMMAND, machine.tick(input(true, true, true, false, false), settings));

		assertEquals(NONE, machine.tick(input(true, true, true, false, false), settings));
		assertEquals(SCREEN_RETRY_SCHEDULED, machine.tick(input(true, true, true, false, false), settings));
		assertEquals(SEND_SELL_COMMAND, machine.tick(input(true, true, true, false, false), settings));

		assertEquals(NONE, machine.tick(input(true, true, true, false, false), settings));
		assertEquals(AUTO_DISABLED, machine.tick(input(true, true, true, false, false), settings));
		assertFalse(machine.isEnabled());
		assertTrue(machine.toggle());
		assertEquals(0, machine.retriesUsed());
	}

	@Test
	void successfulSaleResetsRecoveryCounter() {
		AutoSellSettings settings = settings(2, 1, 100, 1, 1, 3, 2);
		machine.toggle();
		machine.tick(input(true, true, true, false, false), settings);
		machine.tick(input(true, true, true, false, false), settings);
		assertEquals(SCREEN_RETRY_SCHEDULED, machine.tick(input(true, true, true, false, false), settings));
		assertEquals(1, machine.retriesUsed());

		assertEquals(BEGIN_TRANSFER, machine.tick(input(true, false, true, true, false), settings));
		machine.tick(input(true, false, true, true, false), settings);
		assertEquals(CLOSE_SCREEN, machine.tick(input(true, false, true, true, false, true), settings));
		assertEquals(NONE, machine.tick(input(true, true, true, false, false), settings));
		assertEquals(0, machine.retriesUsed());
	}

	@Test
	void lateScreenIsAcceptedDuringRetryDelay() {
		AutoSellSettings settings = settings(2, 1, 100, 1, 2, 3, 2);
		machine.toggle();
		machine.tick(input(true, true, true, false, false), settings);
		machine.tick(input(true, true, true, false, false), settings);
		assertEquals(SCREEN_RETRY_SCHEDULED, machine.tick(input(true, true, true, false, false), settings));

		assertEquals(BEGIN_TRANSFER, machine.tick(input(true, false, true, true, false), settings));
		assertEquals(AutoSellStateMachine.Phase.TRANSFERRING, machine.phase());
	}

	@Test
	void emptyInventorySlotCancelsRetryAndResetsFailureCount() {
		AutoSellSettings settings = settings(2, 1, 100, 1, 2, 3, 2);
		machine.toggle();
		machine.tick(input(true, true, true, false, false), settings);
		machine.tick(input(true, true, true, false, false), settings);
		machine.tick(input(true, true, true, false, false), settings);
		assertEquals(1, machine.retriesUsed());

		assertEquals(NONE, machine.tick(input(true, true, false, false, false), settings));
		assertEquals(0, machine.retriesUsed());
		assertEquals(SEND_SELL_COMMAND, machine.tick(input(true, true, true, false, false), settings));
	}

	@Test
	void disconnectResetsToDisabled() {
		machine.toggle();
		machine.tick(input(false, false, false, false, false), SETTINGS);

		assertFalse(machine.isEnabled());
		assertEquals(AutoSellStateMachine.Phase.DISABLED, machine.phase());
	}

	@Test
	void togglingOffDuringTransferDoesNotRequestAClosingAction() {
		startTransfer(SETTINGS);

		assertFalse(machine.toggle());
		assertEquals(NONE, machine.tick(input(true, false, true, true, false), SETTINGS));
	}

	private void startTransfer(AutoSellSettings settings) {
		machine.toggle();
		assertEquals(SEND_SELL_COMMAND, machine.tick(input(true, true, true, false, false), settings));
		assertEquals(BEGIN_TRANSFER, machine.tick(input(true, false, true, true, false), settings));
	}

	private AutoSellSettings settings(
			int screenTimeoutTicks,
			int clickDelayTicks,
			int clickAckTimeoutTicks,
			int closeDelayTicks,
			int postCloseDelayTicks,
			int retryDelayTicks,
			int maxRetries
	) {
		return settings(
				screenTimeoutTicks,
				AutoSellSettings.DEFAULT_NEAR_FULL_RESYNC_TICKS,
				clickDelayTicks,
				clickAckTimeoutTicks,
				closeDelayTicks,
				postCloseDelayTicks,
				retryDelayTicks,
				maxRetries
		);
	}

	private AutoSellSettings settings(
			int screenTimeoutTicks,
			int nearFullResyncTicks,
			int clickDelayTicks,
			int clickAckTimeoutTicks,
			int closeDelayTicks,
			int postCloseDelayTicks,
			int retryDelayTicks,
			int maxRetries
	) {
		return new AutoSellSettings(
				"Items verkaufen",
				screenTimeoutTicks,
				nearFullResyncTicks,
				SETTINGS.stallCheckTicks(),
				SETTINGS.partialRecheckTicks(),
				SETTINGS.maxFailedRefreshes(),
				AutoSellSettings.DEFAULT_BATCH_SIZE,
				clickDelayTicks,
				clickAckTimeoutTicks,
				closeDelayTicks,
				postCloseDelayTicks,
				retryDelayTicks,
				maxRetries
		);
	}

	private AutoSellStateMachine.Input input(
			boolean inWorld,
			boolean normalGameplay,
			boolean inventoryFull,
			boolean matchingScreen,
			boolean hasNextBatch
	) {
		return input(
				inWorld,
				normalGameplay,
				inventoryFull,
				matchingScreen,
				hasNextBatch,
				false,
				true
		);
	}

	private AutoSellStateMachine.Input input(
			boolean inWorld,
			boolean normalGameplay,
			boolean inventoryFull,
			boolean matchingScreen,
			boolean hasNextBatch,
			boolean transferSucceeded
	) {
		return input(
				inWorld,
				normalGameplay,
				inventoryFull,
				matchingScreen,
				hasNextBatch,
				transferSucceeded,
				true
		);
	}

	private AutoSellStateMachine.Input input(
			boolean inWorld,
			boolean normalGameplay,
			boolean inventoryFull,
			boolean matchingScreen,
			boolean hasNextBatch,
			boolean transferSucceeded,
			boolean batchAcknowledged
	) {
		return new AutoSellStateMachine.Input(
				inWorld,
				normalGameplay,
				inventoryFull ? new InventoryOccupancy(36, 36 * 64) : InventoryOccupancy.EMPTY,
				matchingScreen,
				hasNextBatch,
				transferSucceeded,
				batchAcknowledged
		);
	}

	private AutoSellStateMachine.Input inputWithOccupied(
			boolean inWorld,
			boolean normalGameplay,
			int occupiedInventorySlots,
			boolean matchingScreen,
			boolean hasNextBatch
	) {
		return new AutoSellStateMachine.Input(
				inWorld,
				normalGameplay,
				new InventoryOccupancy(occupiedInventorySlots, occupiedInventorySlots * 64),
				matchingScreen,
				hasNextBatch,
				false,
				true
		);
	}
}

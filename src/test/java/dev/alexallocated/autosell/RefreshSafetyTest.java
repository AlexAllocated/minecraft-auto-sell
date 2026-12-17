package dev.alexallocated.autosell;

import dev.alexallocated.autosell.AutoSellStateMachine.Action;
import dev.alexallocated.autosell.AutoSellStateMachine.Input;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static dev.alexallocated.autosell.AutoSellStateMachine.Action.BATCH_ACKNOWLEDGED;
import static dev.alexallocated.autosell.AutoSellStateMachine.Action.BATCH_TIMED_OUT;
import static dev.alexallocated.autosell.AutoSellStateMachine.Action.BEGIN_TRANSFER;
import static dev.alexallocated.autosell.AutoSellStateMachine.Action.CLOSE_REFRESH_ONLY;
import static dev.alexallocated.autosell.AutoSellStateMachine.Action.CLOSE_SCREEN;
import static dev.alexallocated.autosell.AutoSellStateMachine.Action.NONE;
import static dev.alexallocated.autosell.AutoSellStateMachine.Action.REFRESH_LIMIT_REACHED;
import static dev.alexallocated.autosell.AutoSellStateMachine.Action.SCREEN_RETRY_SCHEDULED;
import static dev.alexallocated.autosell.AutoSellStateMachine.Action.SEND_BATCH;
import static dev.alexallocated.autosell.AutoSellStateMachine.Action.SEND_SELL_COMMAND;
import static dev.alexallocated.autosell.AutoSellStateMachine.Action.SEND_SELL_COMMAND_FOR_RESYNC;
import static dev.alexallocated.autosell.AutoSellStateMachine.Action.SEND_STALL_CHECK;
import static dev.alexallocated.autosell.AutoSellStateMachine.Action.TRANSFER_RETRY_SCHEDULED;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

class RefreshSafetyTest {
	private final AutoSellStateMachine machine = new AutoSellStateMachine();
	private AutoSellSettings settings = AutoSellSettings.defaults();

	@BeforeEach
	void enable() {
		machine.toggle();
	}

	@Test
	void anHourWithNoDepositsOpensExactlyThreeWindowsAndStops() {
		int commands = 0;
		boolean open = false;
		for (int tick = 0; tick < 20 * 3600; tick++) {
			Action action = open ? menu(27, false) : playing(27);
			switch (action) {
				case SEND_STALL_CHECK -> {
					commands++;
					open = true;
				}
				case CLOSE_REFRESH_ONLY -> open = false;
				case REFRESH_LIMIT_REACHED -> assertEquals(3, commands);
				case NONE -> {}
				default -> fail("Unexpected action " + action);
			}
		}
		assertEquals(3, commands);
		assertEquals(3, machine.failedRefreshes());
		assertEquals(0, machine.retriesUsed());
		assertFalse(machine.isEnabled());
		assertEquals(NONE, playing(36));
		assertTrue(machine.toggle());
		assertEquals(0, machine.failedRefreshes());
		assertEquals(SEND_SELL_COMMAND, playing(36));
	}

	@Test
	void customTimersAndLimitApplyEvenWhenTheOccupancyVaries() {
		settings = fastSettings(2);
		checkAfter(3, 20);
		assertEquals(CLOSE_REFRESH_ONLY, menu(21, false));
		assertEquals(NONE, playing(26));
		assertEquals(1, machine.failedRefreshes());
		checkAfter(7, 31);
		assertEquals(CLOSE_REFRESH_ONLY, menu(32, false));
		assertEquals(REFRESH_LIMIT_REACHED, playing(32));
		assertFalse(machine.isEnabled());
	}

	@Test
	void saleAfterAnEmptyCheckResetsStreakAndRestoresFirstInterval() {
		settings = fastSettings(2);
		checkAfter(3, 31);
		assertEquals(CLOSE_REFRESH_ONLY, menu(31, false));
		assertEquals(NONE, playing(31));
		checkAfter(7, 31);
		assertEquals(BEGIN_TRANSFER, menu(36, false));
		assertEquals(1, machine.failedRefreshes());
		assertEquals(SEND_BATCH, menu(36, false));
		assertEquals(BATCH_ACKNOWLEDGED, menu(10, true));
		assertEquals(CLOSE_SCREEN, menu(10, true));
		assertEquals(NONE, playing(0));
		assertEquals(0, machine.failedRefreshes());
		checkAfter(3, 0);
		assertEquals(CLOSE_REFRESH_ONLY, menu(0, false));
		assertEquals(NONE, playing(0));
		assertEquals(1, machine.failedRefreshes());
		assertTrue(machine.isEnabled());
	}

	@Test
	void latePartialWindowCountsOnceEvenWhenCloseMustBeRetried() {
		settings = fastSettings(2);
		checkAfter(3, 30);
		assertEquals(NONE, playing(30));
		assertEquals(SCREEN_RETRY_SCHEDULED, playing(30));
		assertEquals(1, machine.failedRefreshes());
		assertEquals(CLOSE_REFRESH_ONLY, menu(30, false));
		assertEquals(NONE, menu(30, false));
		assertEquals(CLOSE_REFRESH_ONLY, menu(30, false));
		assertEquals(NONE, playing(30));
		assertEquals(1, machine.failedRefreshes());
		assertTrue(machine.isEnabled());
	}

	@Test
	void nearFullRefreshAndWatchdogShareOneLimit() {
		settings = fastSettings(2);
		checkAfter(3, 30);
		assertEquals(CLOSE_REFRESH_ONLY, menu(30, false));
		assertEquals(NONE, playing(30));
		assertEquals(NONE, playing(35));
		assertEquals(SEND_SELL_COMMAND_FOR_RESYNC, playing(35));
		assertEquals(CLOSE_REFRESH_ONLY, menu(32, false));
		assertEquals(REFRESH_LIMIT_REACHED, playing(32));
	}

	@Test
	void slowPickupsIntoTheSameStackPostponeChecksUntilTheyStop() {
		settings = fastSettings(2);
		for (int items = 1; items <= 64; items++) {
			assertEquals(NONE, playing(1, items));
			assertEquals(NONE, playing(1, items));
		}
		assertEquals(NONE, playing(1, 64));
		assertEquals(SEND_STALL_CHECK, playing(1, 64));
		assertEquals(BEGIN_TRANSFER, menu(33, false));
		assertEquals(SEND_BATCH, menu(33, false));
	}

	@Test
	void rearrangingItemsAndFlickeringSlotsDoNotPostponeRecovery() {
		settings = new AutoSellSettings("Items verkaufen", 2, 5, 7, 9, 3, 26, 1, 1, 1, 1, 2, 5);
		assertEquals(NONE, playing(34, 2000));
		assertEquals(NONE, playing(35, 2000));
		assertEquals(NONE, playing(33, 1936));
		assertEquals(NONE, playing(34, 2000));
		assertEquals(SEND_SELL_COMMAND_FOR_RESYNC, playing(33, 1936));
		assertEquals(BEGIN_TRANSFER, menu(34, false));
	}

	@Test
	void unrelatedScreensPauseTheTimerAndIgnoreTheirCounts() {
		settings = fastSettings(2);
		assertEquals(NONE, playing(33, 1900));
		for (int tick = 0; tick < 100; tick++) {
			assertEquals(NONE, machine.tick(new Input(true, false, new InventoryOccupancy(34, 2000),
					false, false, false, false), settings));
		}
		assertEquals(1, machine.idleTicks());
		assertEquals(1900, machine.peakItems());
		assertEquals(NONE, playing(33, 1901));
		assertEquals(0, machine.idleTicks());
		assertEquals(SEND_SELL_COMMAND, playing(36));
	}

	@Test
	void pickupsRestartTheBackoffButOnlyADepositClearsTheFailureCount() {
		settings = fastSettings(2);
		checkAfter(3, 10);
		assertEquals(CLOSE_REFRESH_ONLY, menu(10, false));
		assertEquals(NONE, playing(10));
		for (int tick = 0; tick < 6; tick++) {
			assertEquals(NONE, playing(10, 615));
		}
		assertEquals(NONE, playing(10, 616));
		assertEquals(0, machine.idleTicks());
		assertEquals(1, machine.failedRefreshes());
		for (int tick = 0; tick < 6; tick++) {
			assertEquals(NONE, playing(10, 616));
		}
		assertEquals(SEND_STALL_CHECK, playing(10, 616));
		assertEquals(CLOSE_REFRESH_ONLY, menu(10, false));
		assertEquals(REFRESH_LIMIT_REACHED, playing(10));
	}

	@Test
	void aRefreshThatTransfersNothingIsAlsoAFailure() {
		settings = fastSettings(1);
		checkAfter(3, 30);
		assertEquals(BEGIN_TRANSFER, menu(36, false));
		assertEquals(SEND_BATCH, menu(36, false));
		assertEquals(BATCH_TIMED_OUT, menu(36, false));
		assertEquals(CLOSE_SCREEN, menu(36, false));
		assertEquals(REFRESH_LIMIT_REACHED, playing(36));
	}

	@Test
	void threeMissingStacksStillRespectTheThreeCommandLimitWhenNoDepositArrives() {
		settings = fastSettings(3);
		assertEquals(NONE, playing(33));
		assertEquals(SEND_SELL_COMMAND_FOR_RESYNC, playing(33));
		for (int attempt = 1; attempt <= 3; attempt++) {
			assertEquals(BEGIN_TRANSFER, menu(33, false));
			assertEquals(SEND_BATCH, menu(33, false));
			assertEquals(BATCH_TIMED_OUT, menu(33, false));
			assertEquals(CLOSE_SCREEN, menu(33, false));
			if (attempt < 3) {
				assertEquals(TRANSFER_RETRY_SCHEDULED, playing(33));
				assertEquals(NONE, playing(33));
				assertEquals(SEND_SELL_COMMAND, playing(33));
			} else {
				assertEquals(REFRESH_LIMIT_REACHED, playing(33));
			}
			assertEquals(attempt, machine.failedRefreshes());
		}
		assertFalse(machine.isEnabled());
		assertEquals(NONE, playing(36));
	}

	@Test
	void aNormalSaleRetryCannotBypassTheIdleCheckIfTheInventoryIsNowFilling() {
		settings = fastSettings(3);
		assertEquals(SEND_SELL_COMMAND, playing(36));
		assertEquals(NONE, playing(36));
		assertEquals(SCREEN_RETRY_SCHEDULED, playing(36));
		assertEquals(NONE, playing(33));
		assertEquals(NONE, playing(33));
		assertEquals(NONE, playing(34));
		assertEquals(NONE, playing(35));
		assertEquals(SEND_SELL_COMMAND, playing(36));
		assertEquals(0, machine.failedRefreshes());
	}

	@Test
	void ordinarySaleRetriesUseOnlyTheOriginalRetryBudget() {
		settings = fastSettings(1);
		assertEquals(SEND_SELL_COMMAND, playing(36));
		assertEquals(NONE, playing(36));
		assertEquals(SCREEN_RETRY_SCHEDULED, playing(36));
		assertEquals(0, machine.failedRefreshes());
		assertEquals(1, machine.retriesUsed());
		assertTrue(machine.isEnabled());
	}

	@Test
	void aDisconnectedSessionCannotCarryOverAnEmptyRefresh() {
		settings = fastSettings(2);
		checkAfter(3, 27);
		assertEquals(CLOSE_REFRESH_ONLY, menu(27, false));
		assertEquals(NONE, playing(27));
		assertEquals(1, machine.failedRefreshes());
		machine.reset();
		assertEquals(0, machine.failedRefreshes());
		assertFalse(machine.isEnabled());
	}

	private static AutoSellSettings fastSettings(int limit) {
		return new AutoSellSettings("Items verkaufen", 2, 2, 3, 7, limit, 26, 1, 1, 1, 1, 2, 5);
	}

	private void checkAfter(int ticks, int occupied) {
		for (int i = 1; i < ticks; i++) {
			assertEquals(NONE, playing(occupied));
		}
		assertEquals(SEND_STALL_CHECK, playing(occupied));
	}

	private Action playing(int occupied) {
		return playing(occupied, occupied * 64);
	}

	private Action playing(int occupied, int items) {
		return machine.tick(new Input(true, true, new InventoryOccupancy(occupied, items),
				false, false, false, false), settings);
	}

	private Action menu(int occupied, boolean deposited) {
		return machine.tick(new Input(true, false, new InventoryOccupancy(occupied, occupied * 64), true,
				occupied >= 33 && !deposited, deposited, deposited), settings);
	}
}

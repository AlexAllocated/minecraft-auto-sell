package dev.alexallocated.autosell;

public record AutoSellSettings(
		String windowTitle,
		int screenTimeoutTicks,
		int nearFullResyncTicks,
		int stallCheckTicks,
		int partialRecheckTicks,
		int maxFailedRefreshes,
		int batchSize,
		int clickDelayTicks,
		int clickAckTimeoutTicks,
		int closeDelayTicks,
		int postCloseDelayTicks,
		int retryDelayTicks,
		int maxRetries
) {
	public static final String DEFAULT_WINDOW_TITLE = "Items verkaufen";
	public static final int DEFAULT_SCREEN_TIMEOUT_TICKS = 100;
	public static final int DEFAULT_NEAR_FULL_RESYNC_TICKS = 100;
	public static final int DEFAULT_STALL_CHECK_TICKS = 15 * 20;
	public static final int DEFAULT_PARTIAL_RECHECK_TICKS = 60 * 20;
	public static final int DEFAULT_MAX_FAILED_REFRESHES = 3;
	public static final int DEFAULT_BATCH_SIZE = 26;
	public static final int DEFAULT_CLICK_DELAY_TICKS = 1;
	public static final int DEFAULT_CLICK_ACK_TIMEOUT_TICKS = 100;
	public static final int DEFAULT_CLOSE_DELAY_TICKS = 3;
	public static final int DEFAULT_POST_CLOSE_DELAY_TICKS = 3;
	public static final int DEFAULT_RETRY_DELAY_TICKS = 60;
	public static final int DEFAULT_MAX_RETRIES = 5;

	public static AutoSellSettings defaults() {
		return new AutoSellSettings(
				DEFAULT_WINDOW_TITLE,
				DEFAULT_SCREEN_TIMEOUT_TICKS,
				DEFAULT_NEAR_FULL_RESYNC_TICKS,
				DEFAULT_STALL_CHECK_TICKS,
				DEFAULT_PARTIAL_RECHECK_TICKS,
				DEFAULT_MAX_FAILED_REFRESHES,
				DEFAULT_BATCH_SIZE,
				DEFAULT_CLICK_DELAY_TICKS,
				DEFAULT_CLICK_ACK_TIMEOUT_TICKS,
				DEFAULT_CLOSE_DELAY_TICKS,
				DEFAULT_POST_CLOSE_DELAY_TICKS,
				DEFAULT_RETRY_DELAY_TICKS,
				DEFAULT_MAX_RETRIES
		);
	}

	public static AutoSellSettings sanitized(
			String windowTitle,
			int screenTimeoutTicks,
			int nearFullResyncTicks,
			int stallCheckTicks,
			int partialRecheckTicks,
			int maxFailedRefreshes,
			int batchSize,
			int clickDelayTicks,
			int clickAckTimeoutTicks,
			int closeDelayTicks,
			int postCloseDelayTicks,
			int retryDelayTicks,
			int maxRetries
	) {
		return new AutoSellSettings(
				windowTitle == null || windowTitle.isBlank() ? DEFAULT_WINDOW_TITLE : windowTitle,
				screenTimeoutTicks > 0 ? screenTimeoutTicks : DEFAULT_SCREEN_TIMEOUT_TICKS,
				nearFullResyncTicks > 0 ? nearFullResyncTicks : DEFAULT_NEAR_FULL_RESYNC_TICKS,
				stallCheckTicks > 0 ? stallCheckTicks : DEFAULT_STALL_CHECK_TICKS,
				partialRecheckTicks > 0 ? partialRecheckTicks : DEFAULT_PARTIAL_RECHECK_TICKS,
				maxFailedRefreshes > 0 ? maxFailedRefreshes : DEFAULT_MAX_FAILED_REFRESHES,
				batchSize > 0 ? Math.min(batchSize, InventoryOccupancy.MAIN_INVENTORY_SIZE) : DEFAULT_BATCH_SIZE,
				clickDelayTicks > 0 ? clickDelayTicks : DEFAULT_CLICK_DELAY_TICKS,
				clickAckTimeoutTicks > 0 ? clickAckTimeoutTicks : DEFAULT_CLICK_ACK_TIMEOUT_TICKS,
				closeDelayTicks > 0 ? closeDelayTicks : DEFAULT_CLOSE_DELAY_TICKS,
				postCloseDelayTicks > 0 ? postCloseDelayTicks : DEFAULT_POST_CLOSE_DELAY_TICKS,
				retryDelayTicks > 0 ? retryDelayTicks : DEFAULT_RETRY_DELAY_TICKS,
				maxRetries >= 0 ? maxRetries : DEFAULT_MAX_RETRIES
		);
	}
}

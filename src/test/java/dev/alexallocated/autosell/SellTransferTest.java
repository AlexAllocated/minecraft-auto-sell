package dev.alexallocated.autosell;

import net.minecraft.SharedConstants;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.data.registries.VanillaRegistries;
import net.minecraft.network.protocol.game.ServerboundContainerClickPacket;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.entity.EntityEquipment;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SellTransferTest {
	private Inventory inventory;
	private ChestMenu menu;
	private final List<ServerboundContainerClickPacket> packets = new ArrayList<>();

	@BeforeAll
	static void bootstrap() {
		SharedConstants.tryDetectVersion();
		Bootstrap.bootStrap();
		BuiltInRegistries.DATA_COMPONENT_INITIALIZERS.build(VanillaRegistries.createLookup())
				.forEach(pending -> pending.forEach(Holder.Reference::bindComponents));
	}

	@BeforeEach
	void setUp() {
		inventory = new Inventory(null, new EntityEquipment());
		for (int index = 0; index < InventoryOccupancy.MAIN_INVENTORY_SIZE; index++) {
			inventory.setItem(index, new ItemStack(Items.WHEAT, 64));
		}
		menu = ChestMenu.threeRows(7, inventory);
		menu.getSlot(26).set(new ItemStack(Items.EMERALD));
	}

	private InventoryOccupancy snapshot() {
		return InventoryOccupancy.measure(inventory.getNonEquipmentItems());
	}

	@Test
	void countsItemsAndSlotsAndRejectsIncompleteInventoryData() {
		inventory.setItem(7, ItemStack.EMPTY);
		inventory.setItem(12, new ItemStack(Items.CARROT, 19));
		assertEquals(new InventoryOccupancy(35, 34 * 64 + 19), snapshot());
		assertEquals(InventoryOccupancy.EMPTY,
				InventoryOccupancy.measure(inventory.getNonEquipmentItems().subList(0, 35)));
	}

	@ParameterizedTest
	@ValueSource(ints = {1, 2, 3})
	void stalledInventoryCanStillFillTheSellWindow(int missing) {
		var machine = new AutoSellStateMachine();
		var settings = AutoSellSettings.defaults();
		machine.toggle();
		for (int index : List.of(10, 0, 35).subList(0, missing)) {
			inventory.setItem(index, ItemStack.EMPTY);
		}
		inventory.setItem(9, new ItemStack(Items.WHEAT, 62));
		for (int count = 62; count <= 64; count++) {
			inventory.getItem(9).setCount(count);
			for (int tick = 0; tick < settings.nearFullResyncTicks() - 1; tick++) {
				var frame = new AutoSellStateMachine.Input(true, true, snapshot(), false, false, false, false);
				assertEquals(AutoSellStateMachine.Action.NONE, machine.tick(frame, settings));
			}
		}
		var idle = new AutoSellStateMachine.Input(true, true, snapshot(), false, false, false, false);
		assertEquals(AutoSellStateMachine.Action.NONE, machine.tick(idle, settings));
		assertEquals(AutoSellStateMachine.Action.SEND_SELL_COMMAND_FOR_RESYNC, machine.tick(idle, settings));
		assertTrue(SellTransfer.ready(menu));
		var open = new AutoSellStateMachine.Input(true, false, snapshot(), true, false, false, false);
		assertEquals(AutoSellStateMachine.Action.BEGIN_TRANSFER, machine.tick(open, settings));
		var transfer = new SellTransfer(menu, inventory);
		var ready = new AutoSellStateMachine.Input(true, false, snapshot(), true, transfer.hasNext(), false, false);
		assertEquals(AutoSellStateMachine.Action.SEND_BATCH, machine.tick(ready, settings));
		transfer.sendBatch(settings.batchSize(), packets::add);
		assertEquals(26, packets.size());
		for (var packet : packets) {
			assertEquals(64, menu.quickMoveStack(null, packet.slotNum()).getCount());
		}
		transfer.observe();
		assertTrue(transfer.acknowledged());
		assertEquals(1664, transfer.deposited());
		assertTrue(menu.getSlot(26).getItem().is(Items.EMERALD));
	}

	@Test
	void onePassFillsAll26SlotsWithNoOptimisticEditsAndSurvivesImmediateRefills() {
		SellTransfer transfer = new SellTransfer(menu, inventory);
		transfer.sendBatch(AutoSellSettings.defaults().batchSize(), packets::add);
		assertEquals(26, packets.size());
		assertEquals(26, packets.stream().map(ServerboundContainerClickPacket::slotNum).distinct().count());
		assertEquals(1664, transfer.expectedDeposits());
		assertTrue(menu.getSlot(0).getItem().isEmpty());
		assertFalse(transfer.hasNext());

		for (int i = 0; i < packets.size(); i++) {
			ServerboundContainerClickPacket packet = packets.get(i);
			assertEquals(7, packet.containerId());
			assertEquals(ContainerInput.QUICK_MOVE, packet.containerInput());
			assertTrue(packet.changedSlots().isEmpty());
			assertSame(inventory, menu.getSlot(packet.slotNum()).container);
			assertEquals(64, menu.quickMoveStack(null, packet.slotNum()).getCount());
			menu.getSlot(packet.slotNum()).set(new ItemStack(Items.WHEAT, 64));
			transfer.observe();
			assertEquals(i == 25, transfer.acknowledged());
		}
		assertEquals(1664, transfer.deposited());
		assertTrue(menu.getSlot(26).getItem().is(Items.EMERALD));
		assertTrue(transfer.sendBatch(26, packets::add).isEmpty());
	}

	@Test
	void waitsForInitialMenuDataBeforeReadingApparentlyEmptyPlayerSlots() {
		menu.getSlot(26).set(ItemStack.EMPTY);
		assertFalse(SellTransfer.ready(menu));
		menu.getSlot(26).set(new ItemStack(Items.EMERALD));
		assertTrue(SellTransfer.ready(menu));
		menu.getSlot(26).set(ItemStack.EMPTY);
		menu.incrementStateId();
		assertTrue(SellTransfer.ready(menu));
	}

	@Test
	void partialUpdatesAndButtonChangesCannotAcknowledgeOrReplayABatch() {
		menu.getSlot(26).set(ItemStack.EMPTY);
		SellTransfer transfer = new SellTransfer(menu, inventory);
		transfer.sendBatch(26, packets::add);
		menu.incrementStateId();
		menu.getSlot(26).set(new ItemStack(Items.EMERALD, 64));
		transfer.observe();
		assertEquals(0, transfer.deposited());
		assertFalse(transfer.acknowledged());
		for (int i = 0; i < 25; i++) {
			menu.quickMoveStack(null, packets.get(i).slotNum());
		}
		transfer.observe();
		assertFalse(transfer.acknowledged());
		assertEquals(1600, transfer.deposited());
		assertTrue(transfer.sendBatch(26, packets::add).isEmpty());
		assertEquals(26, packets.size());
	}

	@Test
	void smallerBatchesSupportMixedStacksAndSkipEmptySlotsAndDecorations() {
		menu.getSlot(0).set(new ItemStack(Items.DIAMOND));
		menu.getSlot(27).set(new ItemStack(Items.CARROT, 19));
		menu.getSlot(28).set(new ItemStack(Items.CARROT, 33));
		SellTransfer transfer = new SellTransfer(menu, inventory);
		menu.getSlot(29).set(ItemStack.EMPTY);
		transfer.sendBatch(3, packets::add);
		assertEquals(116, transfer.expectedDeposits());
		assertTrue(transfer.hasNext());
		assertTrue(transfer.sendBatch(3, packets::add).isEmpty());
		packets.forEach(packet -> menu.quickMoveStack(null, packet.slotNum()));
		transfer.observe();
		assertTrue(transfer.acknowledged());
		assertEquals(116, transfer.deposited());
		transfer.sendBatch(1, packets::add);
		assertEquals(4, packets.size());
		assertEquals(180, transfer.expectedDeposits());
		assertFalse(transfer.acknowledged());
	}

	@Test
	void cannotUseAnotherMenuWithTheSameIdOrClickWithACarriedStack() {
		SellTransfer transfer = new SellTransfer(menu, inventory);
		assertTrue(transfer.matches(menu));
		assertFalse(transfer.matches(ChestMenu.threeRows(7, inventory)));
		menu.setCarried(new ItemStack(Items.WHEAT));
		assertFalse(transfer.matches(menu));
		assertTrue(transfer.sendBatch(26, packets::add).isEmpty());
		assertTrue(packets.isEmpty());
	}

	@Test
	void fullSaleFitsTheTargetCycleWithTwoSimulatedHalfSecondWaits() {
		// 26 full stacks per sale at 4M items/hour allows 29.952 ticks at 20 TPS.
		// Model a continuous farm with 10 ticks to open and 10 to see all deposits.
		AutoSellStateMachine machine = new AutoSellStateMachine();
		AutoSellSettings settings = AutoSellSettings.defaults();
		machine.toggle();
		SellTransfer transfer = null;
		int closedAt = -1;
		int sentAt = -1;
		for (int tick = 0; tick < 30; tick++) {
			boolean open = tick >= 10 && closedAt < 0;
			if (sentAt >= 0 && tick == sentAt + 10) {
				for (var packet : packets) {
					menu.quickMoveStack(null, packet.slotNum());
					menu.getSlot(packet.slotNum()).set(new ItemStack(Items.WHEAT, 64));
				}
			}
			if (open && transfer != null) {
				transfer.observe();
			}
			var input = new AutoSellStateMachine.Input(true, !open, snapshot(), open,
					transfer != null && transfer.hasNext(),
					transfer != null && transfer.deposited() > 0,
					transfer != null && transfer.acknowledged());
			var action = machine.tick(input, settings);
			switch (action) {
				case SEND_SELL_COMMAND -> {
					if (tick > 0) {
						assertEquals(28, tick);
						assertEquals(1664, transfer.deposited());
						assertEquals(26, packets.size());
						return;
					}
				}
				case BEGIN_TRANSFER -> transfer = new SellTransfer(menu, inventory);
				case SEND_BATCH -> {
					assertEquals(-1, sentAt);
					transfer.sendBatch(settings.batchSize(), packets::add);
					sentAt = tick;
				}
				case CLOSE_SCREEN -> {
					assertEquals(sentAt + 10 + settings.closeDelayTicks(), tick);
					closedAt = tick;
				}
				case NONE, BATCH_ACKNOWLEDGED -> {}
				default -> throw new AssertionError(action);
			}
		}
		throw new AssertionError("Next sale was late");
	}

	@Test
	void adaptsDownToSingleStackTransfers() {
		assertEquals(13, SellTransfer.reducedBatchSize(26));
		assertEquals(1, SellTransfer.reducedBatchSize(2));
		assertEquals(1, SellTransfer.reducedBatchSize(1));
	}
}

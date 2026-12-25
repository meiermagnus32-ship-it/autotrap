package de.autotrap;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayDeque;

public class AutoTrap implements ClientModInitializer {
    // Höher = schneller, aber Server/Anticheat verwerfen dann eher Blöcke
    private static final int BLOCKS_PER_TICK = 4;
    private static final double REACH = 4.5;

    private record Step(BlockPos pos, Item item) {}

    private final ArrayDeque<Step> queue = new ArrayDeque<>();
    private Player target;
    private int oldSlot = -1;

    @Override
    public void onInitializeClient() {
        KeyMapping key = KeyBindingHelper.registerKeyBinding(new KeyMapping(
                "key.autotrap.trap", InputConstants.Type.KEYSYM,
                InputConstants.KEY_I, KeyMapping.Category.MISC));

        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            if (mc.player == null || mc.level == null) {
                queue.clear();
                oldSlot = -1;
                return;
            }
            while (key.consumeClick()) {
                if (queue.isEmpty()) plan(mc);
            }
            run(mc);
        });
    }

    private void plan(Minecraft mc) {
        target = null;
        double best = REACH * REACH;
        for (Player p : mc.level.players()) {
            if (p == mc.player || !p.isAlive() || p.isSpectator()) continue;
            double d = p.distanceToSqr(mc.player);
            if (d <= best) {
                best = d;
                target = p;
            }
        }
        if (target == null) {
            mc.player.displayClientMessage(Component.literal("Kein Gegner in Reichweite"), true);
            return;
        }
        if (findSlot(mc, Items.COBWEB) < 0 || findSlot(mc, Items.OBSIDIAN) < 0) {
            mc.player.displayClientMessage(Component.literal("Cobweb und Obsidian in die Hotbar legen"), true);
            return;
        }

        BlockPos feet = target.blockPosition();
        // 1. zwei Spinnweben: Füße und Kopf
        queue.add(new Step(feet, Items.COBWEB));
        queue.add(new Step(feet.above(), Items.COBWEB));
        // 2. Wände, zwei Blöcke hoch
        for (int y = 0; y < 2; y++) {
            for (Direction d : Direction.Plane.HORIZONTAL) {
                queue.add(new Step(feet.above(y).relative(d), Items.OBSIDIAN));
            }
        }
        // 3. Deckel (erst Stützblock, dann Mitte)
        queue.add(new Step(feet.above(2).relative(Direction.NORTH), Items.OBSIDIAN));
        queue.add(new Step(feet.above(2), Items.OBSIDIAN));
        oldSlot = mc.player.getInventory().getSelectedSlot();
    }

    private void run(Minecraft mc) {
        int placed = 0;
        while (!queue.isEmpty() && placed < BLOCKS_PER_TICK) {
            if (place(mc, queue.poll())) placed++;
        }
        if (queue.isEmpty() && oldSlot >= 0) {
            mc.player.getInventory().setSelectedSlot(oldSlot);
            oldSlot = -1;
        }
    }

    private boolean place(Minecraft mc, Step step) {
        BlockPos pos = step.pos();
        if (!mc.level.getBlockState(pos).canBeReplaced()) return false;
        if (mc.player.getEyePosition().distanceTo(Vec3.atCenterOf(pos)) > REACH + 0.5) return false;
        // Obsidian kann nicht in einem Spieler stehen
        if (step.item() == Items.OBSIDIAN) {
            AABB box = new AABB(pos);
            if (box.intersects(target.getBoundingBox()) || box.intersects(mc.player.getBoundingBox())) return false;
        }
        int slot = findSlot(mc, step.item());
        if (slot < 0) return false;

        // Zuerst von unten anbauen, sonst an einem Nachbarblock
        for (Direction d : Direction.values()) {
            BlockPos neighbor = pos.relative(d);
            if (mc.level.getBlockState(neighbor).canBeReplaced()) continue;
            Direction face = d.getOpposite();
            Vec3 hit = Vec3.atCenterOf(neighbor)
                    .add(face.getStepX() * 0.5, face.getStepY() * 0.5, face.getStepZ() * 0.5);
            mc.player.getInventory().setSelectedSlot(slot);
            mc.gameMode.useItemOn(mc.player, InteractionHand.MAIN_HAND,
                    new BlockHitResult(hit, face, neighbor, false));
            mc.player.swing(InteractionHand.MAIN_HAND);
            return true;
        }
        return false;
    }

    private int findSlot(Minecraft mc, Item item) {
        for (int i = 0; i < 9; i++) {
            if (mc.player.getInventory().getItem(i).is(item)) return i;
        }
        return -1;
    }
}

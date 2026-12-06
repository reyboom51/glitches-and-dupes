package dev.glitchdupes;

import dev.glitchdupes.mixin.HopperBlockEntityAccessor;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.entity.event.v1.ServerEntityWorldChangeEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.AttackEntityCallback;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.Container;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.decoration.ItemFrame;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ShulkerBoxBlock;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.entity.HopperBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Glitches & Dupes: every method here is performed by hand in the world. Nothing is bound to a key.
 *
 * Dupes: Chest Snap, Portal Echo, Frame Flicker, Rail Wreck, Piston Crush.
 * Glitches: Ice Speed Glitch, Trapdoor Clip, Scroll Cancel, Pearl Freeze, Slab Launch.
 */
public class GlitchDupes implements ModInitializer {
	public static final String MOD_ID = "glitchdupes";
	public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

	/** Server tick counter, shared by every timing window below. */
	private static long now = 0;

	private static final Map<UUID, PlayerData> PLAYERS = new HashMap<>();

	private static PlayerData data(ServerPlayer p) {
		return PLAYERS.computeIfAbsent(p.getUUID(), u -> new PlayerData());
	}

	private static final class PlayerData {
		// speed glitch
		final ArrayDeque<Long> crouchTaps = new ArrayDeque<>();
		boolean lastShift;
		long lastSprint = -1000;
		boolean speedActive;
		long speedStart;
		long lastForward;
		// scroll cancel
		int lastSlot = -1;
		final ArrayDeque<Long> slotChanges = new ArrayDeque<>();
		// trapdoor clip
		BlockPos lastFlickPos;
		long lastFlick = -1000;
		// slab launch
		long chargeStart = -1;
		boolean charged;
		long releasedAt = -1000;
		boolean launched;
		long launchedAt;
	}

	// ------------------------------------------------------------------ init

	@Override
	public void onInitialize() {
		ServerTickEvents.END_SERVER_TICK.register(GlitchDupes::tick);
		ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> PLAYERS.remove(handler.getPlayer().getUUID()));

		// Chest Snap dupe
		PlayerBlockBreakEvents.BEFORE.register((level, player, pos, state, be) -> {
			if (level instanceof ServerLevel sl && player instanceof ServerPlayer sp) chestSnap(sl, sp, pos, be);
			return true;
		});
		// Frame Flicker dupe (second half: the block behind the frame is mined)
		PlayerBlockBreakEvents.AFTER.register((level, player, pos, state, be) -> {
			if (level instanceof ServerLevel sl && player instanceof ServerPlayer sp) frameFlickerBreak(sl, sp, pos);
		});
		// Frame Flicker (first half) and Rail Wreck (the hit)
		AttackEntityCallback.EVENT.register((player, level, hand, entity, hit) -> {
			if (level instanceof ServerLevel sl && player instanceof ServerPlayer sp) {
				frameFlickerHit(sl, sp, entity);
				railWreckHit(sl, sp, entity);
			}
			return InteractionResult.PASS;
		});
		// Rail Wreck (the cart breaks)
		ServerEntityEvents.ENTITY_UNLOAD.register((entity, level) -> railWreckRemoved(level, entity));
		// Piston Crush and Pearl Freeze watch for new entities
		ServerEntityEvents.ENTITY_LOAD.register((entity, level) -> {
			if (entity instanceof ItemEntity ie && entity.tickCount == 0 && !SPAWNED_COPIES.remove(entity.getUUID())) {
				if (isShulker(ie.getItem())) CRUSH_QUEUE.add(new CrushCheck(ie, level, now));
			}
			if (entity.getType() == EntityType.ENDER_PEARL && entity instanceof Projectile pr && pr.getOwner() instanceof ServerPlayer owner) {
				PEARLS.put(entity.getUUID(), new PearlData(pr, owner.getUUID(), now));
			}
		});
		// Portal Echo dupe
		ServerEntityWorldChangeEvents.AFTER_ENTITY_CHANGE_WORLD.register(GlitchDupes::portalItemCrossed);
		ServerEntityWorldChangeEvents.AFTER_PLAYER_CHANGE_WORLD.register(GlitchDupes::portalPlayerCrossed);
		// Trapdoor Clip
		UseBlockCallback.EVENT.register((player, level, hand, hit) -> {
			if (level instanceof ServerLevel sl && player instanceof ServerPlayer sp && hand == InteractionHand.MAIN_HAND) {
				trapdoorFlick(sl, sp, hit.getBlockPos());
			}
			return InteractionResult.PASS;
		});
		// Scroll Cancel + Slab Launch landing
		ServerLivingEntityEvents.ALLOW_DAMAGE.register((entity, source, amount) -> {
			if (entity instanceof ServerPlayer sp && source.is(DamageTypeTags.IS_FALL)) return !cancelFall(sp);
			return true;
		});

		CommandRegistrationCallback.EVENT.register((dispatcher, registry, env) ->
				dispatcher.register(Commands.literal("glitchdupes").executes(ctx -> {
					for (Component line : helpLines()) ctx.getSource().sendSuccess(() -> line, false);
					return 1;
				})));

		LOGGER.info("Glitches & Dupes loaded: 5 dupes, 5 glitches, no keybinds");
	}

	private static void tick(MinecraftServer server) {
		now++;
		for (ServerPlayer player : server.getPlayerList().getPlayers()) {
			PlayerData d = data(player);
			ServerLevel level = player.level();
			Input input = player.getLastClientInput();

			int slot = player.getInventory().getSelectedSlot();
			if (d.lastSlot != -1 && slot != d.lastSlot) d.slotChanges.addLast(now);
			d.lastSlot = slot;
			while (!d.slotChanges.isEmpty() && now - d.slotChanges.peekFirst() > 20) d.slotChanges.pollFirst();

			boolean shift = player.isShiftKeyDown();
			boolean shiftPressed = shift && !d.lastShift;
			boolean shiftReleased = !shift && d.lastShift;
			d.lastShift = shift;

			tickSpeedGlitch(player, d, level, input, shiftPressed);
			tickSlabLaunch(player, d, level, input, shift, shiftReleased);
		}
		tickPearls(server);
		tickCrushQueue();
		pruneOld();
	}

	// ================================================================== DUPES

	// ------------------------------------------------------------------ 1. Chest Snap
	// A chest (or barrel) sits on a hopper that is actively draining it. Break the chest in the
	// split second right after the hopper pulls an item and the chest's contents desync and drop twice.

	private static void chestSnap(ServerLevel level, ServerPlayer player, BlockPos pos, BlockEntity be) {
		if (!(be instanceof ChestBlockEntity) && !(be instanceof BarrelBlockEntity)) return;
		if (!(level.getBlockEntity(pos.below()) instanceof HopperBlockEntity hopper)) return;
		int cooldown = ((HopperBlockEntityAccessor) hopper).glitchdupes$getCooldownTime();
		if (cooldown < 6) {
			if (cooldown > 0) player.displayClientMessage(Component.literal("Too late... the hopper already settled").withStyle(ChatFormatting.GRAY), true);
			return;
		}
		List<ItemStack> copies = copyContents((Container) be);
		if (copies.isEmpty()) return;
		for (ItemStack s : copies) Block.popResource(level, pos, s);
		announceDupe(player, level, Vec3.atCenterOf(pos), "Chest Snap");
	}

	// ------------------------------------------------------------------ 2. Portal Echo
	// Throw an item into a nether/end portal, then follow it through within 7 seconds.
	// The portal "echoes" the item: a second copy comes out with you.

	private record PortalItem(UUID owner, ItemStack stack, ResourceKey<Level> from, ResourceKey<Level> to, long time) {}

	private static final List<PortalItem> PORTAL_ITEMS = new ArrayList<>();

	private static void portalItemCrossed(Entity original, Entity moved, ServerLevel origin, ServerLevel destination) {
		if (!(original instanceof ItemEntity oldItem) || !(moved instanceof ItemEntity newItem)) return;
		Entity owner = oldItem.getOwner();
		if (!(owner instanceof ServerPlayer player)) return;
		PORTAL_ITEMS.add(new PortalItem(player.getUUID(), newItem.getItem().copy(), origin.dimension(), destination.dimension(), now));
	}

	private static void portalPlayerCrossed(ServerPlayer player, ServerLevel origin, ServerLevel destination) {
		boolean any = false;
		for (Iterator<PortalItem> it = PORTAL_ITEMS.iterator(); it.hasNext(); ) {
			PortalItem p = it.next();
			if (!p.owner.equals(player.getUUID()) || now - p.time > 140) continue;
			if (!p.from.equals(origin.dimension()) || !p.to.equals(destination.dimension())) continue;
			it.remove();
			spawnCopy(destination, player.position().add(0, 0.5, 0), p.stack.copy());
			any = true;
		}
		if (any) announceDupe(player, destination, player.position(), "Portal Echo");
	}

	// ------------------------------------------------------------------ 3. Frame Flicker
	// Crouch and punch the item out of an item frame, then mine the block the frame hangs on
	// within 0.75 s. The frame "flickers" and drops the item a second time.

	private record FrameHit(UUID player, ResourceKey<Level> level, BlockPos support, Vec3 at, ItemStack stack, long time) {}

	private static final List<FrameHit> FRAME_HITS = new ArrayList<>();

	private static void frameFlickerHit(ServerLevel level, ServerPlayer player, Entity entity) {
		if (!(entity instanceof ItemFrame frame) || !player.isShiftKeyDown()) return;
		ItemStack item = frame.getItem();
		if (item.isEmpty()) return;
		BlockPos support = frame.getPos().relative(frame.getDirection().getOpposite());
		FRAME_HITS.add(new FrameHit(player.getUUID(), level.dimension(), support, frame.position(), item.copy(), now));
	}

	private static void frameFlickerBreak(ServerLevel level, ServerPlayer player, BlockPos pos) {
		for (Iterator<FrameHit> it = FRAME_HITS.iterator(); it.hasNext(); ) {
			FrameHit h = it.next();
			if (!h.player.equals(player.getUUID()) || !h.level.equals(level.dimension()) || !h.support.equals(pos)) continue;
			it.remove();
			if (now - h.time > 15) {
				player.displayClientMessage(Component.literal("Too slow... the frame caught up").withStyle(ChatFormatting.GRAY), true);
				continue;
			}
			spawnCopy(level, h.at, h.stack.copy());
			announceDupe(player, level, h.at, "Frame Flicker");
		}
	}

	// ------------------------------------------------------------------ 4. Rail Wreck
	// A chest minecart (or hopper minecart) rolling over a POWERED activator rail: break it in one
	// hit while it is on that rail and moving. The cart spills its inventory twice.

	private record CartHit(UUID player, List<ItemStack> copies, long time) {}

	private static final Map<UUID, CartHit> CART_HITS = new HashMap<>();

	private static void railWreckHit(ServerLevel level, ServerPlayer player, Entity entity) {
		if (entity.getType() != EntityType.CHEST_MINECART && entity.getType() != EntityType.HOPPER_MINECART) return;
		if (!(entity instanceof Container container)) return;
		BlockState rail = level.getBlockState(entity.blockPosition());
		if (!rail.is(Blocks.ACTIVATOR_RAIL)) rail = level.getBlockState(entity.blockPosition().below());
		if (!rail.is(Blocks.ACTIVATOR_RAIL) || !rail.getValue(BlockStateProperties.POWERED)) return;
		if (entity.getDeltaMovement().horizontalDistanceSqr() < 0.01) return;
		List<ItemStack> copies = copyContents(container);
		if (!copies.isEmpty()) CART_HITS.put(entity.getUUID(), new CartHit(player.getUUID(), copies, now));
	}

	private static void railWreckRemoved(ServerLevel level, Entity entity) {
		CartHit hit = CART_HITS.remove(entity.getUUID());
		if (hit == null || now - hit.time > 2) return;
		if (entity.getRemovalReason() != Entity.RemovalReason.KILLED) return;
		for (ItemStack s : hit.copies) spawnCopy(level, entity.position().add(0, 0.5, 0), s);
		ServerPlayer player = level.getServer().getPlayerList().getPlayer(hit.player);
		if (player != null) announceDupe(player, level, entity.position(), "Rail Wreck");
	}

	// ------------------------------------------------------------------ 5. Piston Crush
	// Crouch within 4 blocks while a piston crushes a shulker box. The box pops off twice.

	private record CrushCheck(ItemEntity item, ServerLevel level, long time) {}

	private static final List<CrushCheck> CRUSH_QUEUE = new ArrayList<>();
	private static final Set<UUID> SPAWNED_COPIES = new HashSet<>();

	private static boolean isShulker(ItemStack stack) {
		return stack.getItem() instanceof BlockItem bi && bi.getBlock() instanceof ShulkerBoxBlock;
	}

	private static void tickCrushQueue() {
		for (Iterator<CrushCheck> it = CRUSH_QUEUE.iterator(); it.hasNext(); ) {
			CrushCheck c = it.next();
			if (now - c.time < 1) continue; // the piston places its moving block after the drop
			it.remove();
			ItemEntity item = c.item;
			if (item.isRemoved()) continue;
			BlockPos at = item.blockPosition();
			boolean piston = false;
			for (BlockPos p : BlockPos.betweenClosed(at.offset(-1, -1, -1), at.offset(1, 1, 1))) {
				BlockState s = c.level.getBlockState(p);
				if (s.is(Blocks.MOVING_PISTON) || s.is(Blocks.PISTON_HEAD)) { piston = true; break; }
			}
			if (!piston) continue;
			for (ServerPlayer player : c.level.players()) {
				if (player.isShiftKeyDown() && player.distanceToSqr(item) <= 16) {
					spawnCopy(c.level, item.position(), item.getItem().copy());
					announceDupe(player, c.level, item.position(), "Piston Crush");
					break;
				}
			}
		}
	}

	// ================================================================== GLITCHES

	// ------------------------------------------------------------------ 1. Ice Speed Glitch
	// Sprint on any ice, then tap crouch 3 times within one second. Your speed glitches upward
	// (ramps to +150%) and stays as long as you keep holding forward, for up to 45 seconds.

	private static final Identifier SPEED_ID = Identifier.fromNamespaceAndPath(MOD_ID, "speed_glitch");

	private static void tickSpeedGlitch(ServerPlayer player, PlayerData d, ServerLevel level, Input input, boolean shiftPressed) {
		if (player.isSprinting()) d.lastSprint = now;
		if (input.forward()) d.lastForward = now;
		if (shiftPressed) d.crouchTaps.addLast(now);
		while (!d.crouchTaps.isEmpty() && now - d.crouchTaps.peekFirst() > 20) d.crouchTaps.pollFirst();

		AttributeInstance speed = player.getAttribute(Attributes.MOVEMENT_SPEED);
		if (speed == null) return;

		if (!d.speedActive) {
			if (d.crouchTaps.size() >= 3 && now - d.lastSprint <= 15 && onIce(level, player)) {
				d.speedActive = true;
				d.speedStart = now;
				d.crouchTaps.clear();
				announceGlitch(player, level, "SPEED GLITCH", "keep holding forward");
				level.playSound(null, player.getX(), player.getY(), player.getZ(), SoundEvents.RESPAWN_ANCHOR_CHARGE, SoundSource.PLAYERS, 1.0F, 1.8F);
			}
			return;
		}

		long elapsed = now - d.speedStart;
		if (now - d.lastForward > 10 || elapsed > 900 || player.isDeadOrDying()) {
			d.speedActive = false;
			speed.removeModifier(SPEED_ID);
			player.displayClientMessage(Component.literal("speed glitch wore off").withStyle(ChatFormatting.DARK_GRAY), true);
			return;
		}
		double boost = Math.min(1.0, elapsed / 40.0) * 1.5;
		AttributeModifier current = speed.getModifier(SPEED_ID);
		if (current == null || Math.abs(current.amount() - boost) > 0.001) {
			speed.removeModifier(SPEED_ID);
			speed.addTransientModifier(new AttributeModifier(SPEED_ID, boost, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));
		}
		if (now % 2 == 0) {
			level.sendParticles(ParticleTypes.ELECTRIC_SPARK, player.getX(), player.getY() + 0.2, player.getZ(), 3, 0.3, 0.1, 0.3, 0.0);
		}
	}

	private static boolean onIce(ServerLevel level, ServerPlayer player) {
		BlockPos below = BlockPos.containing(player.getX(), player.getY() - 0.2, player.getZ());
		return level.getBlockState(below).is(BlockTags.ICE);
	}

	// ------------------------------------------------------------------ 2. Trapdoor Clip
	// Put a trapdoor on a wall at head height. Face the wall, crouch with an empty hand and flick
	// the trapdoor twice within half a second. You phase through the wall (up to 3 blocks thick).

	private static void trapdoorFlick(ServerLevel level, ServerPlayer player, BlockPos pos) {
		BlockState state = level.getBlockState(pos);
		if (!(state.getBlock() instanceof TrapDoorBlock)) return;
		if (!player.isShiftKeyDown() || !player.getMainHandItem().isEmpty()) return;
		if (player.getEyePosition().distanceToSqr(Vec3.atCenterOf(pos)) > 2.5 * 2.5) return;
		PlayerData d = data(player);
		if (pos.equals(d.lastFlickPos) && now - d.lastFlick <= 10) {
			d.lastFlickPos = null;
			clipThroughWall(level, player);
		} else {
			d.lastFlickPos = pos.immutable();
			d.lastFlick = now;
		}
	}

	private static void clipThroughWall(ServerLevel level, ServerPlayer player) {
		Direction dir = player.getDirection();
		BlockPos start = player.blockPosition();
		boolean hitWall = false;
		for (int i = 1; i <= 5; i++) {
			BlockPos p = start.relative(dir, i);
			boolean free = isFree(level, p) && isFree(level, p.above());
			if (!free) {
				hitWall = true;
			} else if (hitWall) {
				Vec3 from = player.position();
				level.sendParticles(ParticleTypes.REVERSE_PORTAL, from.x, from.y + 1, from.z, 30, 0.3, 0.6, 0.3, 0.05);
				player.teleportTo(p.getX() + 0.5, p.getY(), p.getZ() + 0.5);
				announceGlitch(player, level, "TRAPDOOR CLIP", null);
				level.playSound(null, p, SoundEvents.ENDERMAN_TELEPORT, SoundSource.PLAYERS, 0.8F, 1.8F);
				return;
			}
		}
		player.displayClientMessage(Component.literal("clip failed: the wall is too thick or there's no room behind it").withStyle(ChatFormatting.GRAY), true);
	}

	private static boolean isFree(ServerLevel level, BlockPos p) {
		return level.getBlockState(p).getCollisionShape(level, p).isEmpty();
	}

	// ------------------------------------------------------------------ 3. Scroll Cancel
	// While falling, scroll your hotbar wildly right before you land (4+ slot changes in the
	// last second). The fall damage desyncs and never arrives.

	private static boolean cancelFall(ServerPlayer player) {
		PlayerData d = data(player);
		ServerLevel level = player.level();
		if (d.launched) {
			d.launched = false;
			return true;
		}
		if (d.slotChanges.size() >= 4) {
			d.slotChanges.clear();
			announceGlitch(player, level, "SCROLL CANCEL", "no fall damage");
			level.sendParticles(ParticleTypes.CLOUD, player.getX(), player.getY() + 0.1, player.getZ(), 15, 0.4, 0.05, 0.4, 0.02);
			return true;
		}
		return false;
	}

	// ------------------------------------------------------------------ 4. Pearl Freeze
	// Throw an ender pearl, then within half a second switch to an EMPTY hand and crouch.
	// The pearl freezes in mid-air. It stays frozen while you stay crouched (up to 60 s) and
	// carries on flying the moment you stand up.

	private static final class PearlData {
		final Projectile pearl;
		final UUID owner;
		final long thrown;
		boolean frozen;
		Vec3 savedVelocity;
		Vec3 frozenAt;
		long frozenSince;

		PearlData(Projectile pearl, UUID owner, long thrown) {
			this.pearl = pearl;
			this.owner = owner;
			this.thrown = thrown;
		}
	}

	private static final Map<UUID, PearlData> PEARLS = new HashMap<>();

	private static void tickPearls(MinecraftServer server) {
		for (Iterator<PearlData> it = PEARLS.values().iterator(); it.hasNext(); ) {
			PearlData p = it.next();
			if (p.pearl.isRemoved()) { it.remove(); continue; }
			ServerPlayer owner = server.getPlayerList().getPlayer(p.owner);
			if (!p.frozen) {
				if (now - p.thrown > 10) { it.remove(); continue; }
				if (owner != null && owner.isShiftKeyDown() && owner.getMainHandItem().isEmpty()) {
					p.frozen = true;
					p.savedVelocity = p.pearl.getDeltaMovement();
					p.frozenAt = p.pearl.position();
					p.frozenSince = now;
					p.pearl.setNoGravity(true);
					ServerLevel level = owner.level();
					announceGlitch(owner, level, "PEARL FREEZE", "stand up to release");
					level.playSound(null, p.frozenAt.x, p.frozenAt.y, p.frozenAt.z, SoundEvents.BELL_BLOCK, SoundSource.PLAYERS, 1.0F, 1.6F);
				}
				continue;
			}
			p.pearl.setDeltaMovement(Vec3.ZERO);
			p.pearl.setPos(p.frozenAt.x, p.frozenAt.y, p.frozenAt.z);
			if (p.pearl.level() instanceof ServerLevel pl && now % 5 == 0) {
				pl.sendParticles(ParticleTypes.REVERSE_PORTAL, p.frozenAt.x, p.frozenAt.y, p.frozenAt.z, 4, 0.1, 0.1, 0.1, 0.0);
			}
			if (owner == null || !owner.isShiftKeyDown() || now - p.frozenSince > 1200) {
				p.pearl.setNoGravity(false);
				p.pearl.setDeltaMovement(p.savedVelocity);
				p.pearl.hurtMarked = true;
				it.remove();
			}
		}
	}

	// ------------------------------------------------------------------ 5. Slab Launch
	// Stand on a bottom slab and crouch for 2 seconds until it "charges". Let go of crouch and
	// jump within a quarter second: you're launched high in the direction you're looking.
	// The landing does no damage.

	private static void tickSlabLaunch(ServerPlayer player, PlayerData d, ServerLevel level, Input input, boolean shift, boolean shiftReleased) {
		if (d.launched && player.onGround() && now - d.launchedAt > 10) d.launched = false;

		if (shift && player.onGround() && onBottomSlab(level, player)) {
			if (d.chargeStart < 0) d.chargeStart = now;
			if (!d.charged && now - d.chargeStart >= 40) {
				d.charged = true;
				player.displayClientMessage(Component.literal("slab charged... release and jump").withStyle(ChatFormatting.AQUA), true);
				level.playSound(null, player.getX(), player.getY(), player.getZ(), SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.PLAYERS, 1.0F, 1.4F);
			}
			if (d.charged && now % 4 == 0) {
				level.sendParticles(ParticleTypes.END_ROD, player.getX(), player.getY() + 0.1, player.getZ(), 2, 0.3, 0.0, 0.3, 0.01);
			}
		} else if (!shift) {
			if (shiftReleased && d.charged) d.releasedAt = now;
			d.chargeStart = -1;
			d.charged = false;
		}

		if (now - d.releasedAt <= 5 && input.jump()) {
			d.releasedAt = -1000;
			Vec3 look = player.getLookAngle();
			player.setDeltaMovement(look.x * 1.4, 1.6, look.z * 1.4);
			player.hurtMarked = true;
			d.launched = true;
			d.launchedAt = now;
			announceGlitch(player, level, "SLAB LAUNCH", null);
			level.playSound(null, player.getX(), player.getY(), player.getZ(), SoundEvents.TRIDENT_THUNDER.value(), SoundSource.PLAYERS, 0.6F, 2.0F);
			level.sendParticles(ParticleTypes.CLOUD, player.getX(), player.getY(), player.getZ(), 20, 0.3, 0.1, 0.3, 0.1);
		}
	}

	private static boolean onBottomSlab(ServerLevel level, ServerPlayer player) {
		for (BlockPos p : new BlockPos[]{player.blockPosition(), player.blockPosition().below()}) {
			BlockState s = level.getBlockState(p);
			if (s.getBlock() instanceof SlabBlock && s.getValue(BlockStateProperties.SLAB_TYPE) == SlabType.BOTTOM) return true;
		}
		return false;
	}

	// ================================================================== helpers

	private static List<ItemStack> copyContents(Container c) {
		List<ItemStack> out = new ArrayList<>();
		for (int i = 0; i < c.getContainerSize(); i++) {
			ItemStack s = c.getItem(i);
			if (!s.isEmpty()) out.add(s.copy());
		}
		return out;
	}

	private static void spawnCopy(ServerLevel level, Vec3 at, ItemStack stack) {
		ItemEntity e = new ItemEntity(level, at.x, at.y, at.z, stack);
		e.setDefaultPickUpDelay();
		SPAWNED_COPIES.add(e.getUUID());
		level.addFreshEntity(e);
	}

	private static void announceDupe(ServerPlayer player, ServerLevel level, Vec3 at, String name) {
		MutableComponent msg = Component.literal("|| ").withStyle(ChatFormatting.DARK_PURPLE, ChatFormatting.OBFUSCATED)
				.append(Component.literal("DUPE: " + name).withStyle(s -> s.withObfuscated(false).withColor(ChatFormatting.LIGHT_PURPLE).withBold(true)))
				.append(Component.literal(" ||").withStyle(ChatFormatting.DARK_PURPLE, ChatFormatting.OBFUSCATED));
		player.displayClientMessage(msg, true);
		level.playSound(null, at.x, at.y, at.z, SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.PLAYERS, 1.2F, 0.6F);
		level.playSound(null, at.x, at.y, at.z, SoundEvents.ITEM_PICKUP, SoundSource.PLAYERS, 1.0F, 0.5F);
		level.sendParticles(ParticleTypes.PORTAL, at.x, at.y + 0.5, at.z, 40, 0.4, 0.4, 0.4, 0.3);
	}

	private static void announceGlitch(ServerPlayer player, ServerLevel level, String name, String hint) {
		MutableComponent msg = Component.literal("GLITCH: " + name).withStyle(ChatFormatting.AQUA, ChatFormatting.BOLD);
		if (hint != null) msg.append(Component.literal("  (" + hint + ")").withStyle(s -> s.withBold(false).withColor(ChatFormatting.GRAY)));
		player.displayClientMessage(msg, true);
		level.sendParticles(ParticleTypes.ELECTRIC_SPARK, player.getX(), player.getY() + 1.0, player.getZ(), 25, 0.3, 0.6, 0.3, 0.1);
	}

	private static void pruneOld() {
		PORTAL_ITEMS.removeIf(p -> now - p.time > 200);
		FRAME_HITS.removeIf(h -> now - h.time > 40);
		CART_HITS.values().removeIf(h -> now - h.time > 40);
		if (now % 200 == 0) SPAWNED_COPIES.clear();
	}

	private static List<Component> helpLines() {
		List<Component> l = new ArrayList<>();
		l.add(Component.literal("=== Glitches & Dupes (all done by hand) ===").withStyle(ChatFormatting.LIGHT_PURPLE, ChatFormatting.BOLD));
		l.add(Component.literal("DUPES").withStyle(ChatFormatting.DARK_PURPLE, ChatFormatting.BOLD));
		l.add(line("Chest Snap", "chest on a hopper that drains into another chest. Break the chest right as the hopper pulls an item."));
		l.add(line("Portal Echo", "throw an item into a portal, walk through after it within 7 s."));
		l.add(line("Frame Flicker", "crouch-punch the item out of a frame, mine the block behind the frame within 0.75 s."));
		l.add(line("Rail Wreck", "one-hit a moving chest minecart while it's on a powered activator rail."));
		l.add(line("Piston Crush", "crouch within 4 blocks while a piston crushes a shulker box."));
		l.add(Component.literal("GLITCHES").withStyle(ChatFormatting.DARK_AQUA, ChatFormatting.BOLD));
		l.add(line("Speed Glitch", "sprint on ice, tap crouch 3x fast. Hold forward to keep it."));
		l.add(line("Trapdoor Clip", "trapdoor on a wall at head height, crouch + empty hand, flick it twice fast."));
		l.add(line("Scroll Cancel", "spam-scroll your hotbar right before you land: no fall damage."));
		l.add(line("Pearl Freeze", "throw a pearl, swap to an empty hand + crouch within 0.5 s. Stand up to release."));
		l.add(line("Slab Launch", "crouch on a bottom slab 2 s, release and jump right away."));
		return l;
	}

	private static Component line(String name, String how) {
		return Component.literal(" " + name + ": ").withStyle(ChatFormatting.YELLOW)
				.append(Component.literal(how).withStyle(ChatFormatting.WHITE));
	}
}

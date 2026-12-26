package moon;

import net.minecraft.block.*;
import net.minecraft.block.enums.SlabType;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.item.Item;
import net.minecraft.item.ItemPlacementContext;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.state.property.Properties;
import net.minecraft.state.property.Property;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.RaycastContext;

import java.util.*;

/**
 * Picks a block, walks to a good spot (scaffolding upward with a throwaway block when there is
 * no other way up), eases the camera over and clicks. Survival and creative both walk; nothing flies.
 */
public final class Builder {
    private enum Phase { PICK, MOVE, SCAFFOLD, AIM, CLEAN }
    private enum Mode { PLACE, SLAB_COMPLETE, FLUID, WATERLOG_ADD, WATERLOG_REMOVE }

    private record Plan(BlockPos target, BlockState wanted, PathFinder.Node stand, BlockPos against,
                        Direction side, Vec3d point, Item item, Mode mode) {
        boolean selfTarget() { return mode == Mode.SLAB_COMPLETE || mode == Mode.WATERLOG_ADD || mode == Mode.WATERLOG_REMOVE; }
    }

    private static final Set<String> IMPORTANT = Set.of("facing", "axis", "half", "type", "face", "rotation");
    private static final Item SCAFFOLD_ITEM = Items.DIRT;

    private final MinecraftClient mc = MinecraftClient.getInstance();
    public final Humanizer human = new Humanizer();

    public Schematic schematic;
    public BlockPos origin;
    public boolean running;
    public String status = "Choose a schematic";

    private final Map<BlockPos, BlockState> pending = new HashMap<>();
    private Set<BlockPos> footprint = Set.of();
    private final Map<BlockPos, Integer> cooldown = new HashMap<>();
    private final Map<BlockPos, Integer> failures = new HashMap<>();
    private Phase phase = Phase.PICK;
    private Plan plan;
    private List<PathFinder.Node> path = new ArrayList<>();
    private BlockPos last;
    private Item lastItem;
    private int ticks, wait, phaseTicks, stuckTicks, nextHotbar;
    private Vec3d stuckAt = Vec3d.ZERO;
    private int total;
    private boolean kForward, kBack, kLeft, kRight;

    // scaffolding
    private final List<BlockPos> scaffold = new ArrayList<>();
    private int climbRemaining;
    private int climbStage; // 0 = aiming down to jump, 1 = airborne, 2 = waiting to land
    private double climbJumpY;
    private BlockPos climbLaunch;
    private BlockPos cleanupTarget;

    // ---------- controls ----------

    public void load(Schematic loaded) {
        stop();
        schematic = loaded;
        setOriginHere();
        status = "Loaded " + schematic.blocks.size() + " blocks";
    }

    /** Puts the schematic two blocks in front of the player. */
    public void setOriginHere() {
        if (mc.player == null || schematic == null) return;
        stop();
        Direction facing = mc.player.getHorizontalFacing();
        int width = 0, depth = 0;
        for (BlockPos p : schematic.blocks.keySet()) {
            width = Math.max(width, p.getX() + 1);
            depth = Math.max(depth, p.getZ() + 1);
        }
        BlockPos base = mc.player.getBlockPos();
        origin = switch (facing) {
            case NORTH -> base.add(-width / 2, 0, -depth - 2);
            case SOUTH -> base.add(-width / 2, 0, 3);
            case WEST -> base.add(-width - 2, 0, -depth / 2);
            default -> base.add(3, 0, -depth / 2);
        };
        rebuildPending();
        status = "Build site set in front of you";
    }

    public void toggle() {
        if (running) { stop(); status = "Paused"; return; }
        if (schematic == null || origin == null) { status = "Load a schematic first"; return; }
        if (!mc.isIntegratedServerRunning()) { status = "Singleplayer worlds only"; return; }
        rebuildPending();
        cooldown.clear();
        failures.clear();
        human.reset();
        phase = Phase.PICK;
        running = true;
        status = "Building";
    }

    public void stop() {
        running = false;
        plan = null;
        releaseKeys();
    }

    public float progress() {
        return total == 0 ? 0 : 1f - pending.size() / (float) total;
    }

    /** Items needed for everything in the schematic, biggest first. */
    public List<Map.Entry<Item, Integer>> materials() {
        Map<Item, Integer> counts = new HashMap<>();
        boolean water = false, lava = false;
        if (schematic != null) {
            for (BlockState state : schematic.blocks.values()) {
                if (secondaryHalf(state)) continue;
                if (isFluid(state)) {
                    if (!isSourceFluid(state)) continue;
                    water |= state.getBlock() == Blocks.WATER;
                    lava |= state.getBlock() == Blocks.LAVA;
                    continue;
                }
                Item item = state.getBlock().asItem();
                if (item == Items.AIR) continue;
                int amount = isDoubleSlab(state) ? 2 : 1;
                counts.merge(item, amount, Integer::sum);
                if (needsWaterlog(state)) water = true;
            }
        }
        if (water) counts.merge(Items.WATER_BUCKET, 1, Integer::sum);
        if (lava) counts.merge(Items.LAVA_BUCKET, 1, Integer::sum);
        List<Map.Entry<Item, Integer>> list = new ArrayList<>(counts.entrySet());
        list.sort((a, b) -> b.getValue() - a.getValue());
        return list;
    }

    public void giveCreativeBlocks() {
        ClientPlayerEntity player = mc.player;
        if (player == null || schematic == null) return;
        if (!mc.isIntegratedServerRunning() || !player.getAbilities().creativeMode) {
            status = "Needs a singleplayer creative world";
            return;
        }
        int added = 0, missing = 0;
        for (Map.Entry<Item, Integer> entry : materials()) {
            if (findSlot(entry.getKey()) >= 0) continue;
            int empty = -1;
            for (int i = 0; i < 36; i++) {
                if (player.getInventory().getStack(i).isEmpty()) { empty = i; break; }
            }
            if (empty < 0) { missing++; continue; }
            give(entry.getKey(), empty);
            added++;
        }
        if (findSlot(SCAFFOLD_ITEM) < 0) {
            for (int i = 0; i < 36; i++) {
                if (player.getInventory().getStack(i).isEmpty()) { give(SCAFFOLD_ITEM, i); added++; break; }
            }
        }
        status = "Added " + added + " block types" + (missing > 0 ? ", " + missing + " did not fit" : "");
    }

    // ---------- tick ----------

    public void tick() {
        ClientPlayerEntity player = mc.player;
        if (player == null || mc.world == null) { if (running) stop(); return; }
        ticks++;
        if (!running) return;
        if (!mc.isIntegratedServerRunning()) { stop(); return; }
        if (mc.currentScreen != null) { releaseKeys(); return; }
        if (wait > 0 && phase == Phase.PICK) { wait--; idleLook(player); return; }

        switch (phase) {
            case PICK -> pick(player);
            case MOVE -> move(player);
            case SCAFFOLD -> scaffoldUp(player);
            case AIM -> aim(player);
            case CLEAN -> clean(player);
        }
    }

    private void idleLook(ClientPlayerEntity player) {
        releaseKeys();
        if (plan != null) lookAt(player, plan.point);
    }

    private void pick(ClientPlayerEntity player) {
        releaseKeys();
        pending.entrySet().removeIf(e -> matches(mc.world.getBlockState(e.getKey()), e.getValue()));
        if (pending.isEmpty()) { startCleanOrFinish(); return; }

        List<BlockPos> candidates = new ArrayList<>();
        for (BlockPos pos : pending.keySet()) {
            if (cooldown.getOrDefault(pos, 0) > ticks || failures.getOrDefault(pos, 0) >= 4) continue;
            if (candidateReady(pos, pending.get(pos)) && hasSupport(pos)) candidates.add(pos);
        }
        if (candidates.isEmpty()) {
            if (cooldown.values().stream().anyMatch(t -> t > ticks)) { status = "Looking for another angle"; return; }
            stop();
            status = pending.size() + " blocks left that I can't reach";
            return;
        }
        BlockPos from = last != null ? last : player.getBlockPos();
        // Lowest layer first, then stay close to the last block and keep the same material.
        candidates.sort(Comparator.comparingDouble((BlockPos p) ->
                p.getY() * 1000.0 + Math.sqrt(p.getSquaredDistance(from))
                        + (pending.get(p).getBlock().asItem() == lastItem ? 0 : 2.5)));

        int tried = 0;
        for (BlockPos target : candidates) {
            if (tried++ >= 6) break;
            Plan found = plan(player, target, pending.get(target));
            if (found != null) {
                plan = found;
                RouteResult route = route(player, found.stand);
                if (route != null) {
                    path = route.path;
                    climbRemaining = route.climb;
                    phase = !path.isEmpty() ? Phase.MOVE : (climbRemaining > 0 ? Phase.SCAFFOLD : Phase.AIM);
                    phaseTicks = 0;
                    stuckTicks = 0;
                    if (phase == Phase.SCAFFOLD) { climbStage = 0; climbLaunch = null; }
                    if (phase == Phase.AIM) startDelay();
                    status = "Building, " + pending.size() + " to go";
                    return;
                }
            }
            fail(target);
        }
    }

    private boolean candidateReady(BlockPos pos, BlockState wanted) {
        BlockState there = mc.world.getBlockState(pos);
        if (isFluid(wanted)) return !isSourceFluid(wanted) ? false : there.isReplaceable();
        if (there.getBlock() == wanted.getBlock()) {
            // same block already down: only waterlog may still be wrong
            return waterlogMismatch(there, wanted) != 0;
        }
        if (isDoubleSlab(wanted) && there.isOf(wanted.getBlock())) return true;
        return there.isReplaceable();
    }

    /** +1 needs water added, -1 needs water removed, 0 already matches. */
    private static int waterlogMismatch(BlockState there, BlockState wanted) {
        if (!wanted.contains(Properties.WATERLOGGED) || !there.contains(Properties.WATERLOGGED)) return 0;
        boolean want = wanted.get(Properties.WATERLOGGED), have = there.get(Properties.WATERLOGGED);
        if (want == have) return 0;
        return want ? 1 : -1;
    }

    private void move(ClientPlayerEntity player) {
        if (path.isEmpty()) {
            releaseKeys();
            phase = climbRemaining > 0 ? Phase.SCAFFOLD : Phase.AIM;
            phaseTicks = 0;
            if (phase == Phase.SCAFFOLD) { climbStage = 0; climbLaunch = null; }
            else startDelay();
            return;
        }
        PathFinder.Node next = path.get(0);
        double dx = next.x() + 0.5 - player.getX();
        double dy = next.y() - player.getY();
        double dz = next.z() + 0.5 - player.getZ();
        double flat = Math.sqrt(dx * dx + dz * dz);
        double reach = path.size() == 1 ? 0.3 : 0.55;
        if (flat < reach && Math.abs(dy) < 0.55) { path.remove(0); return; }

        float heading = (float) Math.toDegrees(Math.atan2(-dx, dz));
        // Far away: look where you are going. Close by: keep watching the build and strafe.
        if (path.size() > 4) look(player, heading, 18f);
        else lookAt(player, plan.point);

        float diff = Humanizer.wrap(heading - player.getYaw());
        double speed = player.getVelocity().horizontalLength();
        double closing = path.size() <= 2 ? 0.15 + speed * 3 : 0.15;
        boolean go = flat > closing;

        // Hysteresis: a key stays how it was unless the angle swings well past its threshold,
        // so small camera wobble near a boundary doesn't make the feet stutter.
        kForward = go && (kForward ? Math.abs(diff) < 80f : Math.abs(diff) < 55f);
        kBack = go && (kBack ? Math.abs(diff) > 100f : Math.abs(diff) > 125f);
        kRight = go && (kRight ? (diff > 12f && diff < 168f) : (diff > 30f && diff < 150f));
        kLeft = go && (kLeft ? (diff < -12f && diff > -168f) : (diff < -30f && diff > -150f));
        mc.options.forwardKey.setPressed(kForward);
        mc.options.backKey.setPressed(kBack);
        mc.options.rightKey.setPressed(kRight);
        mc.options.leftKey.setPressed(kLeft);
        mc.options.jumpKey.setPressed(dy > 0.5 && flat < 1.3 && player.isOnGround());
        // Sprinting takes a beat to kick in and eases off again before the final approach,
        // the way a person does rather than snapping to top speed instantly.
        mc.options.sprintKey.setPressed(path.size() > 3 && phaseTicks > 8 && flat > 2.2 && Math.abs(diff) < 35f);

        if (++phaseTicks % 30 == 0) {
            Vec3d now = new Vec3d(player.getX(), player.getY(), player.getZ());
            if (now.distanceTo(stuckAt) < 0.5 && ++stuckTicks >= 2) abandon();
            stuckAt = now;
        }
        if (phaseTicks > 400) abandon();
    }

    /** Climbs straight up by placing a throwaway block underfoot each jump, classic scaffold style. */
    private void scaffoldUp(ClientPlayerEntity player) {
        mc.options.forwardKey.setPressed(false);
        mc.options.leftKey.setPressed(false);
        mc.options.rightKey.setPressed(false);
        mc.options.backKey.setPressed(false);
        mc.options.sprintKey.setPressed(false);
        if (climbRemaining <= 0) {
            mc.options.jumpKey.setPressed(false);
            phase = Phase.AIM;
            phaseTicks = 0;
            startDelay();
            return;
        }
        if (!hold(player, SCAFFOLD_ITEM)) { abandon(); status = "Out of scaffolding blocks"; return; }

        look(player, player.getYaw(), 90f);
        phaseTicks++;
        if (phaseTicks > 200) { abandon(); return; }

        if (climbStage == 0) {
            mc.options.jumpKey.setPressed(false);
            if (player.isOnGround() && player.getPitch() > 82f) {
                climbLaunch = player.getBlockPos();
                climbJumpY = player.getY();
                mc.options.jumpKey.setPressed(true);
                climbStage = 1;
            }
        } else if (climbStage == 1) {
            mc.options.jumpKey.setPressed(false);
            double risen = player.getY() - climbJumpY;
            if (risen > 0.4 && risen < 1.4 && player.getPitch() > 82f) {
                // We jumped from standing ON climbLaunch's support block; click its top face so
                // the new block appears right where our feet were, not at the air we jumped out of.
                BlockPos support = climbLaunch.down();
                HitResult hit = player.raycast(player.getBlockInteractionRange(), 1.0f, false);
                if (hit instanceof BlockHitResult block && block.getType() == HitResult.Type.BLOCK
                        && block.getBlockPos().equals(support) && block.getSide() == Direction.UP) {
                    mc.interactionManager.interactBlock(player, Hand.MAIN_HAND, block);
                    player.swingHand(Hand.MAIN_HAND);
                    scaffold.add(climbLaunch);
                    climbRemaining--;
                    climbStage = 2;
                }
            } else if (risen >= 1.4) {
                climbStage = 2; // missed the window; land and try again
            }
        } else if (player.isOnGround()) {
            climbStage = 0;
            phaseTicks = 0;
        }
    }

    private void aim(ClientPlayerEntity player) {
        releaseKeys();
        BlockState there = mc.world.getBlockState(plan.target);
        if (matches(there, plan.wanted)) { done(); return; }
        boolean held = plan.mode == Mode.PLACE || plan.mode == Mode.SLAB_COMPLETE
                ? hold(player, plan.item) : holdFluidItem(player, plan.item);
        if (!held) {
            stop();
            status = "Out of " + new ItemStack(plan.item).getName().getString();
            return;
        }
        boolean sneak = needsSneak(mc.world.getBlockState(plan.against));
        mc.options.sneakKey.setPressed(sneak);
        lookAt(player, plan.point);
        phaseTicks++;
        if (wait > 0) { wait--; return; }
        if (sneak && phaseTicks < 4) return;

        HitResult hit = player.raycast(player.getBlockInteractionRange(), 1.0f, false);
        if (hit instanceof BlockHitResult block && block.getType() == HitResult.Type.BLOCK
                && block.getBlockPos().equals(plan.against) && block.getSide() == plan.side
                && accepts(player, block)) {
            mc.interactionManager.interactBlock(player, Hand.MAIN_HAND, block);
            player.swingHand(Hand.MAIN_HAND);
            if (plan.mode == Mode.PLACE || plan.mode == Mode.SLAB_COMPLETE) lastItem = plan.item;
            done();
        } else if (phaseTicks > 60) {
            abandon();
        }
    }

    private void done() {
        last = plan.target;
        cooldown.put(plan.target, ticks + 6);
        plan = null;
        phase = Phase.PICK;
        wait = 1;
    }

    private void abandon() {
        releaseKeys();
        if (plan != null) fail(plan.target);
        plan = null;
        climbRemaining = 0;
        phase = Phase.PICK;
    }

    private void fail(BlockPos pos) {
        failures.merge(pos, 1, Integer::sum);
        cooldown.put(pos, ticks + 100);
    }

    private void startDelay() {
        boolean switched = lastItem != null && plan.item != lastItem;
        boolean fiddly = plan.wanted.getProperties().stream().anyMatch(p -> IMPORTANT.contains(p.getName()));
        boolean newLayer = last != null && plan.target.getY() > last.getY();
        wait = human.delay(switched, fiddly, newLayer);
    }

    // ---------- cleanup ----------

    private void startCleanOrFinish() {
        if (scaffold.isEmpty()) { stop(); status = "Finished"; return; }
        phase = Phase.CLEAN;
        cleanupTarget = null;
        status = "Clearing " + scaffold.size() + " scaffold blocks";
    }

    private void clean(ClientPlayerEntity player) {
        if (scaffold.isEmpty()) { stop(); status = "Finished"; return; }
        BlockPos below = player.getBlockPos().down();
        if (!scaffold.contains(below)) {
            // Not standing on scaffolding any more; nothing safe left to do automatically.
            status = "Finished (" + scaffold.size() + " scaffold blocks left over - break them yourself)";
            scaffold.clear();
            stop();
            return;
        }
        releaseKeys();
        look(player, player.getYaw(), 90f);
        if (player.getPitch() < 85f) return;
        boolean creative = player.getAbilities().creativeMode;
        if (creative) {
            mc.interactionManager.attackBlock(below, Direction.UP);
            scaffold.remove(below);
        } else {
            if (!below.equals(cleanupTarget)) {
                mc.interactionManager.attackBlock(below, Direction.UP);
                cleanupTarget = below;
            } else {
                mc.interactionManager.updateBlockBreakingProgress(below, Direction.UP);
            }
            if (mc.world.getBlockState(below).isAir()) {
                scaffold.remove(below);
                cleanupTarget = null;
            }
        }
    }

    // ---------- planning ----------

    private boolean hasSupport(BlockPos pos) {
        for (Direction d : Direction.values()) {
            BlockState state = mc.world.getBlockState(pos.offset(d));
            if (!state.isAir() && !state.isReplaceable()) return true;
        }
        return !mc.world.getBlockState(pos).isReplaceable();
    }

    private Plan plan(ClientPlayerEntity player, BlockPos target, BlockState wanted) {
        List<PathFinder.Node> stands = new ArrayList<>();
        BlockPos here = player.getBlockPos();
        stands.add(new PathFinder.Node(here.getX(), here.getY(), here.getZ()));
        for (int x = -4; x <= 4; x++) {
            for (int z = -4; z <= 4; z++) {
                for (int y = -3; y <= 5; y++) {
                    PathFinder.Node n = new PathFinder.Node(target.getX() + x, target.getY() + y, target.getZ() + z);
                    if (standableOrScaffoldable(n)) stands.add(n);
                }
            }
        }
        BlockPos from = here;
        // Strongly prefer not moving at all; otherwise a short walk, two to three blocks from the work.
        stands.subList(1, stands.size()).sort(Comparator.comparingDouble(n -> {
            double moved = Math.sqrt(from.getSquaredDistance(n.x(), n.y(), n.z()));
            double away = Math.sqrt(target.getSquaredDistance(n.x(), n.y(), n.z()));
            return moved * 1.6 + Math.abs(away - 2.6) * 1.0;
        }));

        int checked = 0;
        for (PathFinder.Node n : stands) {
            if (checked++ > 70) break;
            if (!standableOrScaffoldable(n)) continue;
            if (n.x() == target.getX() && n.z() == target.getZ()
                    && (n.y() == target.getY() || n.y() + 1 == target.getY())) continue;
            boolean grounded = checked == 1;
            Vec3d eye = grounded ? player.getEyePos() : new Vec3d(n.x() + 0.5, n.y() + 1.62, n.z() + 0.5);
            Plan p = faceFrom(player, target, wanted, n, eye);
            if (p != null) return p;
        }
        return null;
    }

    private boolean standableOrScaffoldable(PathFinder.Node n) {
        PathFinder.Grid grid = grid();
        if (PathFinder.standable(grid, n, false)) return true;
        int baseY = groundY(n.x(), n.z(), n.y());
        return baseY != Integer.MIN_VALUE && n.y() - baseY <= 20 && !footprint.contains(bp(n));
    }

    private Plan faceFrom(ClientPlayerEntity player, BlockPos target, BlockState wanted,
                          PathFinder.Node stand, Vec3d eye) {
        BlockState there = mc.world.getBlockState(target);
        Mode mode;
        Item item;
        int waterlog = waterlogMismatch(there, wanted);
        if (there.getBlock() == wanted.getBlock() && waterlog != 0) {
            mode = waterlog > 0 ? Mode.WATERLOG_ADD : Mode.WATERLOG_REMOVE;
            item = waterlog > 0 ? Items.WATER_BUCKET : Items.BUCKET;
        } else if (isFluid(wanted)) {
            mode = Mode.FLUID;
            item = wanted.getBlock() == Blocks.WATER ? Items.WATER_BUCKET : Items.LAVA_BUCKET;
        } else if (isDoubleSlab(wanted) && there.isOf(wanted.getBlock())) {
            mode = Mode.SLAB_COMPLETE;
            item = wanted.getBlock().asItem();
        } else {
            mode = Mode.PLACE;
            item = wanted.getBlock().asItem();
        }

        if (mode == Mode.SLAB_COMPLETE || mode == Mode.WATERLOG_ADD || mode == Mode.WATERLOG_REMOVE) {
            for (Direction side : Direction.values()) {
                Plan p = tryFace(player, target, wanted, target, side, stand, eye, item, mode, 0);
                if (p != null) return p;
            }
            return null;
        }

        for (Direction toNeighbour : Direction.values()) {
            BlockPos against = target.offset(toNeighbour);
            BlockState support = mc.world.getBlockState(against);
            if (support.isAir() || support.isReplaceable()) continue;
            Direction side = toNeighbour.getOpposite();
            for (int attempt = 0; attempt < 4; attempt++) {
                Plan p = tryFace(player, target, wanted, against, side, stand, eye, item, mode, attempt);
                if (p != null) return p;
            }
        }
        return null;
    }

    private Plan tryFace(ClientPlayerEntity player, BlockPos target, BlockState wanted, BlockPos against,
                         Direction side, PathFinder.Node stand, Vec3d eye, Item item, Mode mode, int attempt) {
        Vec3d point = facePoint(against, side, attempt);
        if (eye.distanceTo(point) > player.getBlockInteractionRange() - 0.4) return null;
        BlockHitResult ray = mc.world.raycast(new RaycastContext(eye, point.subtract(
                side.getOffsetX() * 0.02, side.getOffsetY() * 0.02, side.getOffsetZ() * 0.02),
                RaycastContext.ShapeType.OUTLINE, RaycastContext.FluidHandling.NONE, player));
        if (ray.getType() != HitResult.Type.BLOCK || !ray.getBlockPos().equals(against) || ray.getSide() != side) {
            return null;
        }
        float yaw = player.getYaw(), pitch = player.getPitch();
        float[] angles = angles(eye, point);
        player.setYaw(angles[0]);
        player.setPitch(angles[1]);
        BlockHitResult tryHit = new BlockHitResult(point, side, against, false);
        boolean fits = acceptsFor(target, wanted, mode, tryHit);
        player.setYaw(yaw);
        player.setPitch(pitch);
        return fits ? new Plan(target, wanted, stand, against, side, point, item, mode) : null;
    }

    private Vec3d facePoint(BlockPos pos, Direction side, int attempt) {
        Box box = shapeBox(pos);
        double x = pos.getX(), y = pos.getY(), z = pos.getZ();
        double mid = (box.minY + box.maxY) / 2.0;
        double v = attempt % 2 == 0 ? human.spot(box.minY, mid) : human.spot(mid, box.maxY);
        return switch (side) {
            case UP -> new Vec3d(x + human.spot(box.minX, box.maxX), y + box.maxY, z + human.spot(box.minZ, box.maxZ));
            case DOWN -> new Vec3d(x + human.spot(box.minX, box.maxX), y + box.minY, z + human.spot(box.minZ, box.maxZ));
            case NORTH -> new Vec3d(x + human.spot(box.minX, box.maxX), y + v, z + box.minZ);
            case SOUTH -> new Vec3d(x + human.spot(box.minX, box.maxX), y + v, z + box.maxZ);
            case WEST -> new Vec3d(x + box.minX, y + v, z + human.spot(box.minZ, box.maxZ));
            case EAST -> new Vec3d(x + box.maxX, y + v, z + human.spot(box.minZ, box.maxZ));
        };
    }

    /** The real shape of the block, so a torch, fence post or slab gets clicked where it truly is. */
    private Box shapeBox(BlockPos pos) {
        BlockState state = mc.world.getBlockState(pos);
        var shape = state.getOutlineShape(mc.world, pos);
        return shape.isEmpty() ? new Box(0, 0, 0, 1, 1, 1) : shape.getBoundingBox();
    }

    /** Would clicking here, facing this way, produce the block the schematic wants? */
    private boolean accepts(ClientPlayerEntity player, BlockHitResult hit) {
        return acceptsFor(plan.target, plan.wanted, plan.mode, hit);
    }

    private boolean acceptsFor(BlockPos target, BlockState wanted, Mode mode, BlockHitResult hit) {
        return switch (mode) {
            case FLUID -> hit.getBlockPos().offset(hit.getSide()).equals(target) && mc.world.getBlockState(target).isReplaceable();
            case WATERLOG_ADD, WATERLOG_REMOVE -> hit.getBlockPos().equals(target)
                    && mc.world.getBlockState(target).getBlock() == wanted.getBlock();
            case SLAB_COMPLETE -> {
                ItemStack stack = new ItemStack(wanted.getBlock().asItem());
                if (stack.isEmpty()) yield false;
                ItemPlacementContext context = new ItemPlacementContext(mc.player, Hand.MAIN_HAND, stack, hit);
                BlockState result = wanted.getBlock().getPlacementState(context);
                yield context.getBlockPos().equals(target) && result != null && isDoubleSlab(result);
            }
            case PLACE -> {
                ItemStack stack = new ItemStack(wanted.getBlock().asItem());
                if (stack.isEmpty()) yield false;
                ItemPlacementContext context = new ItemPlacementContext(mc.player, Hand.MAIN_HAND, stack, hit);
                if (!context.getBlockPos().equals(target)) yield false;
                BlockState result = wanted.getBlock().getPlacementState(context);
                yield result != null && result.canPlaceAt(mc.world, target) && matches(result, wanted);
            }
        };
    }

    private static boolean matches(BlockState actual, BlockState wanted) {
        if (actual.getBlock() != wanted.getBlock()) return false;
        if (waterlogMismatch(actual, wanted) != 0) return false;
        for (Property<?> property : wanted.getProperties()) {
            String name = property.getName();
            if (!IMPORTANT.contains(name) || name.equals("hinge")) continue;
            if (property == Properties.CHEST_TYPE || property == Properties.STAIR_SHAPE) continue;
            if (!actual.contains(property) || !actual.get(property).equals(wanted.get(property))) return false;
        }
        return true;
    }

    private static boolean isFluid(BlockState state) { return state.getBlock() instanceof FluidBlock; }

    private static boolean isSourceFluid(BlockState state) {
        for (Property<?> p : state.getProperties()) {
            if (p.getName().equals("level")) return ((Integer) state.get(p)) == 0;
        }
        return true;
    }

    private static boolean needsWaterlog(BlockState state) {
        return state.contains(Properties.WATERLOGGED) && state.get(Properties.WATERLOGGED);
    }

    private static boolean isDoubleSlab(BlockState state) {
        return state.getBlock() instanceof SlabBlock && state.get(Properties.SLAB_TYPE) == SlabType.DOUBLE;
    }

    /** The top of a door or head of a bed appears by itself. */
    private static boolean secondaryHalf(BlockState state) {
        if (state.contains(Properties.DOUBLE_BLOCK_HALF)
                && state.get(Properties.DOUBLE_BLOCK_HALF).asString().equals("upper")) return true;
        return state.contains(Properties.BED_PART) && state.get(Properties.BED_PART).asString().equals("head");
    }

    private void rebuildPending() {
        pending.clear();
        Set<BlockPos> occupied = new HashSet<>();
        for (Map.Entry<BlockPos, BlockState> e : schematic.blocks.entrySet()) {
            BlockPos at = origin.add(e.getKey());
            occupied.add(at);
            if (secondaryHalf(e.getValue())) continue;
            if (isFluid(e.getValue()) && !isSourceFluid(e.getValue())) continue; // left to spread naturally
            if (e.getValue().getBlock().asItem() == Items.AIR && !isFluid(e.getValue())) continue;
            pending.put(at, e.getValue());
        }
        footprint = occupied;
        total = pending.size();
        last = null;
        lastItem = null;
        scaffold.clear();
        climbRemaining = 0;
    }

    private static BlockPos bp(PathFinder.Node n) { return new BlockPos(n.x(), n.y(), n.z()); }

    private PathFinder.Grid grid() {
        return new PathFinder.Grid() {
            public boolean passable(int x, int y, int z) {
                BlockPos p = new BlockPos(x, y, z);
                BlockState s = mc.world.getBlockState(p);
                return s.getCollisionShape(mc.world, p).isEmpty() && !s.isOf(Blocks.LAVA) && !s.isOf(Blocks.FIRE);
            }

            public boolean solid(int x, int y, int z) {
                BlockPos p = new BlockPos(x, y, z);
                return !mc.world.getBlockState(p).getCollisionShape(mc.world, p).isEmpty();
            }
        };
    }

    /** Searches downward for the first standable floor, or MIN_VALUE if none within range. */
    private int groundY(int x, int z, int fromY) {
        PathFinder.Grid grid = grid();
        int bottom = Math.max(mc.world.getBottomY(), fromY - 60);
        for (int y = fromY - 1; y >= bottom; y--) {
            PathFinder.Node n = new PathFinder.Node(x, y, z);
            if (PathFinder.standable(grid, n, false) && !footprint.contains(bp(n))) return y;
        }
        return Integer.MIN_VALUE;
    }

    private record RouteResult(List<PathFinder.Node> path, int climb) {}

    private RouteResult route(ClientPlayerEntity player, PathFinder.Node goal) {
        BlockPos p = player.getBlockPos();
        PathFinder.Node start = new PathFinder.Node(p.getX(), p.getY(), p.getZ());
        PathFinder.Grid grid = grid();

        List<PathFinder.Node> direct = PathFinder.find(grid, start, goal, false, 6000);
        if (direct != null) return new RouteResult(direct, 0);

        int baseY = groundY(goal.x(), goal.z(), goal.y());
        if (baseY == Integer.MIN_VALUE || goal.y() <= baseY) return null;
        for (int y = baseY + 1; y <= goal.y(); y++) {
            if (footprint.contains(new BlockPos(goal.x(), y, goal.z()))) return null;
        }
        PathFinder.Node base = new PathFinder.Node(goal.x(), baseY, goal.z());
        List<PathFinder.Node> toBase = PathFinder.find(grid, start, base, false, 6000);
        if (toBase == null) return null;
        return new RouteResult(toBase, goal.y() - baseY);
    }

    // ---------- camera, inventory, keys ----------

    private static float[] angles(Vec3d eye, Vec3d point) {
        Vec3d d = point.subtract(eye);
        double flat = Math.sqrt(d.x * d.x + d.z * d.z);
        return new float[] {
                (float) Math.toDegrees(Math.atan2(-d.x, d.z)),
                (float) -Math.toDegrees(Math.atan2(d.y, flat))
        };
    }

    private void lookAt(ClientPlayerEntity player, Vec3d point) {
        float[] a = angles(player.getEyePos(), point);
        look(player, a[0], a[1]);
    }

    private void look(ClientPlayerEntity player, float yaw, float pitch) {
        float[] next = human.turn(player.getYaw(), player.getPitch(), yaw, pitch);
        player.setYaw(next[0]);
        player.setPitch(next[1]);
    }

    private int findSlot(Item item) {
        for (int i = 0; i < 36; i++) {
            if (mc.player.getInventory().getStack(i).isOf(item)) return i;
        }
        return -1;
    }

    private void give(Item item, int index) {
        ItemStack stack = new ItemStack(item, item.getMaxCount());
        mc.player.getInventory().setStack(index, stack);
        mc.interactionManager.clickCreativeStack(stack, index < 9 ? 36 + index : index);
    }

    private boolean hold(ClientPlayerEntity player, Item item) {
        int slot = findSlot(item);
        if (slot < 0) {
            if (!player.getAbilities().creativeMode) return false;
            slot = nextHotbar;
            nextHotbar = (nextHotbar + 1) % 9;
            give(item, slot);
        } else if (slot >= 9) {
            int hotbar = nextHotbar;
            nextHotbar = (nextHotbar + 1) % 9;
            mc.interactionManager.clickSlot(player.playerScreenHandler.syncId, slot, hotbar, SlotActionType.SWAP, player);
            slot = hotbar;
        }
        if (player.getInventory().getSelectedSlot() != slot) player.getInventory().setSelectedSlot(slot);
        return true;
    }

    /** Buckets are not used up; in creative we just keep handing over a full one. */
    private boolean holdFluidItem(ClientPlayerEntity player, Item item) {
        if (player.getAbilities().creativeMode) {
            int slot = nextHotbar;
            nextHotbar = (nextHotbar + 1) % 9;
            give(item, slot);
            if (player.getInventory().getSelectedSlot() != slot) player.getInventory().setSelectedSlot(slot);
            return true;
        }
        return hold(player, item);
    }

    private static boolean needsSneak(BlockState state) {
        Block b = state.getBlock();
        return state.hasBlockEntity() || b instanceof DoorBlock || b instanceof TrapdoorBlock
                || b instanceof FenceGateBlock || b instanceof ButtonBlock || b instanceof LeverBlock
                || b == Blocks.CRAFTING_TABLE || b instanceof AnvilBlock;
    }

    private void releaseKeys() {
        if (mc.options == null) return;
        mc.options.forwardKey.setPressed(false);
        mc.options.backKey.setPressed(false);
        mc.options.leftKey.setPressed(false);
        mc.options.rightKey.setPressed(false);
        mc.options.jumpKey.setPressed(false);
        mc.options.sneakKey.setPressed(false);
        mc.options.sprintKey.setPressed(false);
        kForward = kBack = kLeft = kRight = false;
    }

    /** A read-only view of what's still left to place, for the ghost renderer and HUD. */
    public Map<BlockPos, BlockState> pendingView() { return pending; }

    /** The remaining steps of the current walk, for the ghost renderer's path trail. */
    public List<PathFinder.Node> pathView() { return path; }

    /** The block the builder is working toward right now, or null between picks. */
    public BlockPos nextTarget() { return plan != null ? plan.target : null; }
}

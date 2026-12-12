package com.clothlife.focus;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseRailBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.EndRodBlock;
import net.minecraft.world.level.block.FlowerPotBlock;
import net.minecraft.world.level.block.LiquidBlockContainer;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.block.WebBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Core spell logic for Holy Light Descent (release-to-cast, wall-piercing horizontal-XZ range targeting,
 * zero auto-snap, sky-high 12.0f damage column, water-washable fragile block clearing) and Arcaea-style
 * Memory Glass Shards (hold-to-channel, unobstructed near-player halo spawn, dynamic live crosshair homing,
 * ultra-low mana cost) shared across standalone and Wizardry Redux modes.
 */
public final class FocusSpells {
    public static final int MODE_HOLY_LIGHT = 0;
    public static final int MODE_GLASS_SHARD = 1;
    public static final int SPELL_COUNT = 2;

    private static final String TAG_MODE = "focus_spell_mode";
    public static final float HOLY_LIGHT_MANA = 25.0f;
    public static final float HOLY_LIGHT_DAMAGE = 12.0f;
    public static final float SHARD_MANA = 1.0f;
    /** Maximum 2D horizontal (XZ) cast range for Holy Light — Y height axis is NOT counted! */
    public static final double HOLY_LIGHT_RANGE = 30.0;
    /** Maximum thickness (blocks) of a thin vertical building wall that Holy Light pierces; deeper rock is treated as a solid cliff. */
    private static final double MAX_WALL_PIERCE_THICKNESS = 4.25;
    public static final double SHARD_TRACK_RANGE = 64.0;
    public static final int HOLY_LIGHT_CHARGE_TICKS = 18;
    public static final int HOLY_LIGHT_COOLDOWN_TICKS = 30;
    public static final int SHARD_CHANNEL_INTERVAL_TICKS = 5;

    private static final Map<UUID, Integer> HALO_SLOT_INDEX = new ConcurrentHashMap<>();

    // Candidate local offsets (right, up, forward) for unobstructed Arcaea halo spawn around the caster
    private static final double[][] HALO_OFFSETS = {
            { 1.55,  0.42,  0.10},
            {-1.55,  0.48,  0.10},
            { 1.95,  0.08, -0.35},
            {-1.95,  0.12, -0.35},
            { 1.15,  0.86, -0.15},
            {-1.15,  0.86, -0.15},
            { 2.20,  0.58, -0.55},
            {-2.20,  0.58, -0.55},
            { 1.35, -0.18,  0.30},
            {-1.35, -0.18,  0.30},
            // Closer indoor/tunnel fallbacks
            { 0.85,  0.35,  0.35},
            {-0.85,  0.35,  0.35},
            { 0.55,  0.55,  0.45},
            {-0.55,  0.55,  0.45}
    };

    private FocusSpells() {}

    public static int getMode(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return MODE_HOLY_LIGHT;
        CompoundTag tag = stack.getTag();
        if (tag == null) return MODE_HOLY_LIGHT;
        return tag.getInt(TAG_MODE) == MODE_GLASS_SHARD ? MODE_GLASS_SHARD : MODE_HOLY_LIGHT;
    }

    public static int stepMode(int current, int direction) {
        int step = direction >= 0 ? 1 : -1;
        return Math.floorMod(current + step, SPELL_COUNT);
    }

    public static int cycleMode(ItemStack stack, Player player, int direction) {
        int next = stepMode(getMode(stack), direction);
        stack.getOrCreateTag().putInt(TAG_MODE, next);
        return next;
    }

    public static void toggleMode(ItemStack stack, Player player) {
        cycleMode(stack, player, 1);
    }

    public static ItemStack findHeldStandaloneFocus(Player player) {
        if (player == null || !FocusConfig.isFocusItemEnabled()) return ItemStack.EMPTY;
        ItemStack main = player.getMainHandItem();
        if (main.is(FocusMod.FOCUS.get()) && !FocusWizardryBridge.isWizardryCastItem(main)) {
            return main;
        }
        ItemStack off = player.getOffhandItem();
        if (off.is(FocusMod.FOCUS.get()) && !FocusWizardryBridge.isWizardryCastItem(off)) {
            return off;
        }
        return ItemStack.EMPTY;
    }

    public static void handleServerSpellSwitch(ServerPlayer player, int direction) {
        if (!FocusConfig.isFocusItemEnabled()) return;
        ItemStack stack = findHeldStandaloneFocus(player);
        if (stack.isEmpty()) return;
        cycleMode(stack, player, direction);
    }

    // =========================================================================
    //  WALL-PIERCING, HORIZONTAL-XZ-LIMITED, ZERO-AUTOSNAP HOLY LIGHT TARGETING
    // =========================================================================

    public static Vec3 resolveHolyLightTarget(Player player) {
        return resolveGroundedHolyLightTarget(player.level(), player, player.getEyePosition(), player.getLookAngle());
    }

    /**
     * Resolves Holy Light's target point strictly along the player's continuous crosshair ray:
     * <ul>
     *   <li><b>ZERO auto-snap</b>: never magnetizes onto entities and never snaps to block centers.</li>
     *   <li><b>Horizontal-only range limit</b>: enforces {@code sqrt((x - ex)^2 + (z - ez)^2) <= HOLY_LIGHT_RANGE}
     *       while completely ignoring the Y height axis (controllable even from 100+ blocks high in the sky!).</li>
     *   <li><b>Underside projection ({@code DOWN})</b>: aiming up at the underside of an overhanging platform,
     *       bridge, balcony, or roof immediately projects straight UP onto that platform's exposed top surface
     *       directly above the crosshair!</li>
     *   <li><b>Pierces vertical walls ({@code NORTH/SOUTH/EAST/WEST})</b>: vertical walls do NOT stop the ray —
     *       players can cast cleanly through walls onto floors/platforms behind them!</li>
     *   <li><b>Always grounded on a solid block surface</b>: never floats into the sky.</li>
     * </ul>
     */
    public static Vec3 resolveGroundedHolyLightTarget(Level level, Player player, Vec3 eyePos, Vec3 lookVec) {
        Vec3 dir = lookVec.lengthSqr() > 1.0e-6 ? lookVec.normalize() : new Vec3(0.0, 0.0, 1.0);
        double hSpeed = Math.sqrt(dir.x * dir.x + dir.z * dir.z);

        // Enforce 2D horizontal XZ distance limit ONLY (excluding Y height axis!)
        double tHorizMax = hSpeed > 1.0e-4 ? (HOLY_LIGHT_RANGE / hSpeed) : Double.POSITIVE_INFINITY;
        double minBuild = level.getMinBuildHeight();
        double maxBuild = level.getMaxBuildHeight();
        double tVertMax;
        if (dir.y < -1.0e-4) {
            tVertMax = Math.max(1.0, (minBuild - eyePos.y) / dir.y);
        } else if (dir.y > 1.0e-4) {
            tVertMax = Math.max(1.0, (maxBuild - eyePos.y) / dir.y);
        } else {
            tVertMax = Double.POSITIVE_INFINITY;
        }
        double tMax = Math.min(Math.min(tHorizMax, tVertMax), 512.0);
        Vec3 rayEnd = eyePos.add(dir.scale(tMax));

        // Trace ray:
        // - Direction.UP   -> exact continuous top surface hit!
        // - Direction.DOWN -> project straight UP onto the exposed upper surface of the intersected platform/overhang!
        // - NORTH/SOUTH/EAST/WEST -> pierce straight through vertical walls onto floors/platforms behind them!
        double curT = 0.0;
        for (int iter = 0; iter < 28 && curT < tMax - 0.05; iter++) {
            Vec3 curPos = eyePos.add(dir.scale(curT));
            BlockHitResult hit = level.clip(new ClipContext(
                    curPos, rayEnd, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
            if (hit.getType() != HitResult.Type.BLOCK) {
                break;
            }

            Direction face = hit.getDirection();
            Vec3 hitLoc = hit.getLocation();

            // Direct hit on a horizontal solid top surface: exact continuous crosshair ground point!
            if (face == Direction.UP) {
                return hitLoc;
            }

            // Underside hit (Direction.DOWN, e.g. looking up at an overhanging platform, bridge, balcony, or roof):
            // project straight UP through the intersected block column onto its exposed upper surface!
            if (face == Direction.DOWN) {
                BlockPos hitBp = hit.getBlockPos();
                int bx = hitBp.getX();
                int bz = hitBp.getZ();
                int maxY = level.getMaxBuildHeight() - 1;
                for (int y = hitBp.getY(); y <= maxY; y++) {
                    BlockPos upPos = new BlockPos(bx, y, bz);
                    if (isSolidBlock(level, upPos) && !isSolidBlock(level, upPos.above())) {
                        return new Vec3(hitLoc.x, getSolidTopYAt(level, upPos, hitLoc.x, hitLoc.z), hitLoc.z);
                    }
                }
                return new Vec3(hitLoc.x, getSolidTopYAt(level, hitBp, hitLoc.x, hitLoc.z), hitLoc.z);
            }

            // Vertical face (NORTH/SOUTH/EAST/WEST):
            // Distinguish thin vertical building walls (<= 4.25m thick with open air behind -> pierce through!)
            // from deep solid cliffs/mountains (> 4.25m solid rock -> NEVER tunnel into caves or jump to 30m plateau!).
            double hitT = hitLoc.subtract(eyePos).dot(dir);
            double probeT = Math.max(curT + 0.08, hitT + 0.05);
            double wallLimitT = Math.min(tMax, hitT + MAX_WALL_PIERCE_THICKNESS);
            boolean emergedIntoAir = false;

            while (probeT < wallLimitT) {
                Vec3 p = eyePos.add(dir.scale(probeT));
                if (!isSolidAtPoint(level, p)) {
                    emergedIntoAir = true;
                    break;
                }
                probeT += 0.16;
            }

            if (emergedIntoAir) {
                // Cleared a thin vertical wall into open air behind it — keep tracing for the floor/platform behind!
                curT = probeT;
                continue;
            }

            // Did not emerge along the 3D ray within 4.25m:
            // A. Check if aiming downward through the base of a THIN vertical wall (<= 4.15m horizontally)
            //    where the downward ray crossed floor level inside the wall thickness:
            if (dir.y < -0.02 && hSpeed > 1.0e-4) {
                double fx = dir.x / hSpeed;
                double fz = dir.z / hSpeed;
                double probeY = hitLoc.y + 0.12;
                for (double d = 0.35; d <= 4.15; d += 0.32) {
                    Vec3 hProbe = new Vec3(hitLoc.x + fx * d, probeY, hitLoc.z + fz * d);
                    if (!isSolidAtPoint(level, hProbe)) {
                        Vec3 behindFloor = trySnapDown(level, player, hProbe.x, hProbe.y, hProbe.z, 6.0);
                        if (behindFloor != null && behindFloor.y <= hitLoc.y + 0.25) {
                            double tFloor = Mth.clamp((behindFloor.y - eyePos.y) / dir.y, hitT, tMax);
                            Vec3 crossPt = eyePos.add(dir.scale(tFloor));
                            return new Vec3(crossPt.x, behindFloor.y, crossPt.z);
                        }
                        break;
                    }
                }
            }

            // B. Deep solid cliff / mountain wall (> 4m solid rock, no room behind):
            //    Anchor smoothly & monotonically without jumping!
            //    Project slightly outward from the sheer cliff face and drop ALL THE WAY down (full world height,
            //    not capped at 10m!) onto the exposed ravine floor/ledge directly at the cliff base.
            BlockPos bp = hit.getBlockPos();
            double frontX = hitLoc.x + face.getStepX() * 0.22;
            double frontZ = hitLoc.z + face.getStepZ() * 0.22;
            double fullDropDepth = Math.max(1.0, (hitLoc.y + 0.05) - minBuild);
            Vec3 cliffFoot = trySnapDown(level, player, frontX, hitLoc.y + 0.05, frontZ, fullDropDepth);
            if (cliffFoot != null) {
                // Only step onto the top face automatically if this is a low 1-block ground curb/stair riser (<= 1.25m tall)
                if (!isSolidBlock(level, bp.above())) {
                    double stepTopY = getSolidTopYAt(level, bp, hitLoc.x - face.getStepX() * 0.04, hitLoc.z - face.getStepZ() * 0.04);
                    if (stepTopY - cliffFoot.y <= 1.25) {
                        return new Vec3(hitLoc.x - face.getStepX() * 0.04, stepTopY, hitLoc.z - face.getStepZ() * 0.04);
                    }
                }
                // Sheer cliff wall: stay calmly anchored at the foot of the cliff while pitching up/down!
                return cliffFoot;
            }

            // C. Over-void sheer cliff (e.g. End island outer rim with no floor beneath): climb smoothly onto cliff rim
            double rimX = hitLoc.x - face.getStepX() * 0.04;
            double rimZ = hitLoc.z - face.getStepZ() * 0.04;
            int maxY = level.getMaxBuildHeight() - 1;
            for (int y = bp.getY(); y <= maxY; y++) {
                BlockPos upPos = new BlockPos(bp.getX(), y, bp.getZ());
                if (isSolidBlock(level, upPos) && !isSolidBlock(level, upPos.above())) {
                    return new Vec3(rimX, getSolidTopYAt(level, upPos, rimX, rimZ), rimZ);
                }
            }
            return new Vec3(rimX, getSolidTopYAt(level, bp, rimX, rimZ), rimZ);
        }

        // Reached max horizontal XZ distance (e.g. aiming at sky, or horizontally through a wall into air):
        // Clamp strictly to 2D horizontal max range along player's XZ look direction and snap vertically to solid ground!
        Vec3 flatXZ;
        if (hSpeed > 1.0e-4) {
            flatXZ = new Vec3(dir.x / hSpeed, 0.0, dir.z / hSpeed);
        } else {
            float yawRad = (float) Math.toRadians(player.getYRot());
            flatXZ = new Vec3(-Mth.sin(yawRad), 0.0, Mth.cos(yawRad));
        }

        double clampedHoriz = Math.min(HOLY_LIGHT_RANGE, hSpeed * tMax);
        double targetX = eyePos.x + flatXZ.x * clampedHoriz;
        double targetZ = eyePos.z + flatXZ.z * clampedHoriz;
        // Reference altitude: prefer the ray endpoint height (handles both indoor rooms behind walls AND high cliffs!)
        double refY = Mth.clamp(rayEnd.y, minBuild + 2.0, maxBuild - 2.0);
        Vec3 grounded = snapToSolidSurface(level, player, targetX, refY, targetZ, player.getY());
        if (grounded != null) {
            return grounded;
        }

        // Over-void safety: step inward along XZ toward player until finding solid ground
        for (int step = 6; step >= 1; step--) {
            double dist = clampedHoriz * (step / 7.0);
            double sx = eyePos.x + flatXZ.x * dist;
            double sz = eyePos.z + flatXZ.z * dist;
            Vec3 probe = snapToSolidSurface(level, player, sx, refY, sz, player.getY());
            if (probe != null) {
                return probe;
            }
        }

        // Last-resort fallback: solid surface beneath player's own feet
        Vec3 underFeet = trySnapDown(level, player, player.getX(), player.getY() + 0.5, player.getZ(), 256.0);
        return underFeet != null ? underFeet : new Vec3(player.getX(), Math.floor(player.getY()), player.getZ());
    }

    /**
     * Snaps column (x, z) vertically onto a solid block top surface, supporting open sky,
     * interior rooms behind walls, hills, and 100+ block altitude drops.
     */
    private static Vec3 snapToSolidSurface(Level level, Player player, double x, double rayY, double z, double playerY) {
        int minBuild = level.getMinBuildHeight();
        int maxBuild = level.getMaxBuildHeight() - 1;

        // 1. If the ray height (e.g. inside a room behind a wall, or high in sky) is in air, clip straight down to floor/ground!
        double startY = Mth.clamp(rayY, minBuild + 1.0, maxBuild);
        if (!isSolidAtPoint(level, new Vec3(x, startY, z))) {
            Vec3 hit = trySnapDown(level, player, x, startY, z, startY - minBuild);
            if (hit != null) {
                return hit;
            }
        }

        // 2. Try starting slightly above player altitude (handles aiming upward while standing under a cave ceiling or beside a hill)
        double localTop = Mth.clamp(playerY + 12.0, minBuild + 1.0, maxBuild);
        if (!isSolidAtPoint(level, new Vec3(x, localTop, z))) {
            Vec3 hit = trySnapDown(level, player, x, localTop, z, localTop - minBuild);
            if (hit != null) {
                return hit;
            }
        }

        // 3. If column at rayY/playerY is inside a hillside/mountain, climb upward to emerge onto its open top surface
        int bx = Mth.floor(x);
        int bz = Mth.floor(z);
        int byStart = Mth.clamp(Mth.floor(Math.max(rayY, playerY)), minBuild, maxBuild - 1);
        for (int dy = 0; dy <= 64; dy++) {
            int y = byStart + dy;
            if (y >= maxBuild) break;
            BlockPos pos = new BlockPos(bx, y, bz);
            if (isSolidBlock(level, pos) && !isSolidBlock(level, pos.above())) {
                return new Vec3(x, getSolidTopY(level, pos), z);
            }
        }

        // 4. Full sky-to-bedrock clip fallback
        return trySnapDown(level, player, x, maxBuild, z, maxBuild - minBuild);
    }

    private static Vec3 trySnapDown(Level level, Player player, double x, double fromY, double z, double depth) {
        double toY = Math.max(level.getMinBuildHeight(), fromY - depth);
        if (fromY <= toY) return null;
        BlockHitResult hit = level.clip(new ClipContext(
                new Vec3(x, fromY, z),
                new Vec3(x, toY, z),
                ClipContext.Block.COLLIDER,
                ClipContext.Fluid.NONE,
                player));
        if (hit.getType() == HitResult.Type.BLOCK) {
            if (Math.abs(hit.getLocation().y - fromY) < 0.01 && isSolidAtPoint(level, new Vec3(x, fromY, z))) {
                return null;
            }
            return hit.getLocation();
        }
        return null;
    }

    private static boolean isSolidBlock(Level level, BlockPos pos) {
        BlockState state = level.getBlockState(pos);
        return !state.isAir() && !state.getCollisionShape(level, pos).isEmpty();
    }

    private static boolean isSolidAtPoint(Level level, Vec3 p) {
        BlockPos bp = BlockPos.containing(p);
        BlockState state = level.getBlockState(bp);
        if (state.isAir()) return false;
        VoxelShape shape = state.getCollisionShape(level, bp);
        if (shape.isEmpty()) return false;
        double lx = p.x - bp.getX();
        double ly = p.y - bp.getY();
        double lz = p.z - bp.getZ();
        for (AABB box : shape.toAabbs()) {
            if (lx >= box.minX - 1e-4 && lx <= box.maxX + 1e-4
                    && ly >= box.minY - 1e-4 && ly <= box.maxY + 1e-4
                    && lz >= box.minZ - 1e-4 && lz <= box.maxZ + 1e-4) {
                return true;
            }
        }
        return false;
    }

    private static double getSolidTopY(Level level, BlockPos pos) {
        VoxelShape shape = level.getBlockState(pos).getCollisionShape(level, pos);
        return pos.getY() + (shape.isEmpty() ? 1.0 : shape.max(Direction.Axis.Y));
    }

    private static double getSolidTopYAt(Level level, BlockPos pos, double worldX, double worldZ) {
        VoxelShape shape = level.getBlockState(pos).getCollisionShape(level, pos);
        if (shape.isEmpty()) {
            return pos.getY() + 1.0;
        }
        double lx = worldX - pos.getX();
        double lz = worldZ - pos.getZ();
        double bestMaxY = Double.NEGATIVE_INFINITY;
        for (AABB box : shape.toAabbs()) {
            if (lx >= box.minX - 1e-4 && lx <= box.maxX + 1e-4
                    && lz >= box.minZ - 1e-4 && lz <= box.maxZ + 1e-4) {
                if (box.maxY > bestMaxY) {
                    bestMaxY = box.maxY;
                }
            }
        }
        if (bestMaxY > Double.NEGATIVE_INFINITY) {
            return pos.getY() + bestMaxY;
        }
        return pos.getY() + shape.max(Direction.Axis.Y);
    }

    // =========================================================================
    //  DYNAMIC CROSSHAIR TARGETING FOR ARCAEA GLASS SHARDS
    // =========================================================================

    /**
     * Structured live crosshair aim result distinguishing an actual entity/block target from an open-sky look ray,
     * allowing guided glass shards to track real targets accurately while cruising smoothly along open sky rays
     * without backward snapping or midair orbiting.
     */
    public record LiveAimResult(Vec3 targetPos, boolean isSkyRay, Vec3 eyePos, Vec3 lookDir) {}

    public static Vec3 resolveLiveCrosshairTarget(Level level, Player player, double maxRange) {
        return resolveLiveCrosshairAim(level, player, maxRange).targetPos();
    }

    public static LiveAimResult resolveLiveCrosshairAim(Level level, Player player, double maxRange) {
        Vec3 eye = player.getEyePosition();
        Vec3 look = player.getLookAngle().normalize();
        Vec3 rayEnd = eye.add(look.scale(maxRange));

        BlockHitResult blockHit = level.clip(new ClipContext(
                eye, rayEnd, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
        Vec3 cappedEnd = blockHit.getType() == HitResult.Type.BLOCK ? blockHit.getLocation() : rayEnd;
        double blockDistSq = blockHit.getType() == HitResult.Type.BLOCK
                ? cappedEnd.distanceToSqr(eye)
                : maxRange * maxRange;

        AABB searchBox = new AABB(eye, cappedEnd).inflate(1.25);
        // Support ALL projectile-hittable entities: LivingEntity, EndCrystal, EnderDragonPart (PartEntity),
        // ShulkerBullet, Ghast Fireball, Boat, Minecart, ItemFrame, Painting, ArmorStand, etc.
        EntityHitResult entityHit = ProjectileUtil.getEntityHitResult(
                level, player, eye, cappedEnd, searchBox,
                e -> e != player
                        && !e.isSpectator()
                        && e.isAlive()
                        && e.canBeHitByProjectile()
                        && !(e instanceof GlassShardProjectile));
        if (entityHit != null && entityHit.getLocation().distanceToSqr(eye) < blockDistSq) {
            return new LiveAimResult(entityHit.getEntity().getBoundingBox().getCenter(), false, eye, look);
        }
        if (blockHit.getType() == HitResult.Type.BLOCK) {
            return new LiveAimResult(blockHit.getLocation(), false, eye, look);
        }
        return new LiveAimResult(rayEnd, true, eye, look);
    }

    // =========================================================================
    //  HOLY LIGHT RELEASE, SKY-HIGH 12 DMG HITBOX & WATER-WASHABLE CLEARING
    // =========================================================================

    public static void releaseHolyLight(ServerLevel level, ServerPlayer player, int chargeTicks) {
        if (chargeTicks < HOLY_LIGHT_CHARGE_TICKS) return;
        if (player.getCooldowns().isOnCooldown(FocusMod.FOCUS.get())) return;
        if (!consumeMana(player, HOLY_LIGHT_MANA)) return;

        Vec3 target = resolveHolyLightTarget(player);
        executeHolyLight(level, player, target);
        if (!player.isCreative()) {
            player.getCooldowns().addCooldown(FocusMod.FOCUS.get(), HOLY_LIGHT_COOLDOWN_TICKS);
        }
    }

    /**
     * Core Holy Light Celestial Descent execution:
     * <ul>
     *   <li>Broadcasts sky-high 3D celestial pillar + temporary visual-only scorched-earth ground decal.</li>
     *   <li>Deals {@code 12.0f} knockback-free magic damage inside a very tall vertical column
     *       ({@code target.y - 2} up to {@code max(target.y + 180, maxBuildHeight + 16)}).</li>
     *   <li>Cleanly breaks water-washable fragile blocks (grass, flowers, crops, torches, redstone,
     *       carpets, cobwebs, snow layers, rails, etc.) while strictly protecting solid/tile/door/sign blocks.</li>
     * </ul>
     */
    public static void executeHolyLight(ServerLevel level, ServerPlayer player, Vec3 target) {
        // Destroy water-washable fragile blocks first so client terrain capture sees cleared ground cleanly
        clearWaterWashableBlocks(level, player, target);

        // Broadcast by horizontal XZ distance so sky-high casters (Y+150+) always see their own strike VFX
        FocusNetwork.broadcastNearHorizontal(level, target.x, target.z, 128.0,
                new FocusNetwork.HolyLightVfx(target.x, target.y, target.z));

        level.playSound(null, target.x, target.y, target.z,
                SoundEvents.BEACON_ACTIVATE, SoundSource.PLAYERS, 0.95f, 1.38f);
        level.playSound(null, target.x, target.y, target.z,
                SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.PLAYERS, 1.0f, 1.25f);
        level.playSound(null, target.x, target.y, target.z,
                SoundEvents.CONDUIT_ACTIVATE, SoundSource.PLAYERS, 0.55f, 1.45f);

        // Very tall sacred AoE damage column (reaches flying mobs & high sky targets!), strictly ZERO knockback
        double maxDamageY = Math.max(target.y + 180.0, level.getMaxBuildHeight() + 16.0);
        AABB box = new AABB(
                target.x - 2.8, target.y - 2.0, target.z - 2.8,
                target.x + 2.8, maxDamageY, target.z + 2.8);
        for (LivingEntity entity : level.getEntitiesOfClass(LivingEntity.class, box)) {
            if (entity == player) continue;
            Vec3 prevVel = entity.getDeltaMovement();
            entity.hurt(level.damageSources().indirectMagic(player, player), HOLY_LIGHT_DAMAGE);
            entity.setDeltaMovement(prevVel);
        }
    }

    private static void clearWaterWashableBlocks(ServerLevel level, ServerPlayer caster, Vec3 target) {
        int cx = Mth.floor(target.x);
        int cy = Mth.floor(target.y);
        int cz = Mth.floor(target.z);
        double maxRadSq = 3.15 * 3.15;
        int minY = Math.max(level.getMinBuildHeight(), cy - 1);
        int maxY = Math.min(level.getMaxBuildHeight() - 1, cy + 6);

        BlockPos.MutableBlockPos mpos = new BlockPos.MutableBlockPos();
        for (int dx = -3; dx <= 3; dx++) {
            for (int dz = -3; dz <= 3; dz++) {
                double bx = (cx + dx) + 0.5 - target.x;
                double bz = (cz + dz) + 0.5 - target.z;
                if (bx * bx + bz * bz > maxRadSq) continue;
                for (int y = maxY; y >= minY; y--) {
                    mpos.set(cx + dx, y, cz + dz);
                    BlockState state = level.getBlockState(mpos);
                    if (isWaterWashableFragileBlock(level, mpos, state)) {
                        level.destroyBlock(mpos, true, caster);
                    }
                }
            }
        }
    }

    /**
     * Matches Minecraft 1.20.1 flowing-water washable fragile blocks (following {@code FlowingFluid.canHoldFluid}),
     * while strictly protecting solid motion-blocking blocks, block entities (chests/furnaces/signs/banners),
     * doors, beds, ladders, portals, fluids, and indestructible blocks.
     */
    private static boolean isWaterWashableFragileBlock(Level level, BlockPos pos, BlockState state) {
        if (state.isAir()) return false;
        if (!state.getFluidState().isEmpty()) return false;
        if (state.hasBlockEntity()) return false;
        if (state.getDestroySpeed(level, pos) < 0.0f) return false;

        Block block = state.getBlock();
        // Rails are classic fragile water-washable blocks (explicitly allowed even though waterloggable since 1.17)
        if (block instanceof BaseRailBlock) {
            return true;
        }
        // Protect waterloggable architectural/decor blocks (lanterns, chains, candles, slabs, stairs, fences,
        // trapdoors, iron bars, glass panes, lightning rods, dripstone, scaffolding, amethyst buds, etc.)
        if (block instanceof LiquidBlockContainer) {
            return false;
        }
        if (block instanceof DoorBlock
                || block instanceof EndRodBlock
                || block instanceof FlowerPotBlock
                || state.is(BlockTags.ALL_SIGNS)
                || state.is(BlockTags.BANNERS)
                || state.is(BlockTags.BEDS)
                || state.is(BlockTags.FENCE_GATES)
                || state.is(BlockTags.TRAPDOORS)
                || state.is(Blocks.LADDER)
                || state.is(Blocks.SUGAR_CANE)
                || state.is(Blocks.BUBBLE_COLUMN)
                || state.is(Blocks.NETHER_PORTAL)
                || state.is(Blocks.END_PORTAL)
                || state.is(Blocks.END_GATEWAY)
                || state.is(Blocks.STRUCTURE_VOID)
                || state.is(Blocks.BARRIER)
                || state.is(Blocks.LIGHT)) {
            return false;
        }

        // Cobwebs & thin snow layers (<= 3 layers) are classic water-washable fragile blocks
        if (block instanceof WebBlock) {
            return true;
        }
        if (block instanceof SnowLayerBlock) {
            return state.getValue(SnowLayerBlock.LAYERS) <= 3;
        }

        // Exact vanilla FlowingFluid.canHoldFluid rule: non-motion-blocking blocks (grass, flowers, crops,
        // saplings, torches, redstone dust/repeaters/comparators, buttons, levers, pressure plates, rails,
        // carpets, vines, lily pads, string/tripwire, mushrooms, dead bushes, etc.)
        return !state.blocksMotion();
    }

    // =========================================================================
    //  ARCAEA GLASS SHARDS (UNOBSTRUCTED HALO SPAWN + LIVE CROSSHAIR TRACKING)
    // =========================================================================

    public static boolean channelGlassShardStandalone(ServerLevel level, ServerPlayer player, InteractionHand hand) {
        if (!consumeMana(player, SHARD_MANA)) return false;
        spawnArcaeaHaloShard(level, player, hand, -1);
        return true;
    }

    public static void spawnArcaeaHaloShard(ServerLevel level, ServerPlayer player, InteractionHand hand, int forcedVariant) {
        Vec3 aimTarget = resolveLiveCrosshairTarget(level, player, SHARD_TRACK_RANGE);
        Vec3 spawnPos = findUnobstructedHaloPosition(level, player, aimTarget);

        Vec3 initDir = aimTarget.subtract(spawnPos);
        if (initDir.lengthSqr() < 0.04) {
            initDir = player.getLookAngle().normalize();
        } else {
            initDir = initDir.normalize();
        }

        GlassShardProjectile proj = new GlassShardProjectile(level, player);
        if (forcedVariant >= 0) {
            proj.setVariant(forcedVariant & 3);
        }
        proj.setPos(spawnPos.x, spawnPos.y, spawnPos.z);
        proj.beginHaloManifest(initDir, 4);
        level.addFreshEntity(proj);

        level.playSound(null, spawnPos.x, spawnPos.y, spawnPos.z,
                SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.PLAYERS, 0.60f,
                1.56f + level.random.nextFloat() * 0.28f);
    }

    public static void spawnGlassShardVolley(ServerLevel level, ServerPlayer player, int count) {
        int clamped = Math.max(1, Math.min(7, count));
        for (int i = 0; i < clamped; i++) {
            spawnArcaeaHaloShard(level, player, InteractionHand.MAIN_HAND, i & 3);
        }
    }

    private static Vec3 findUnobstructedHaloPosition(Level level, Player player, Vec3 aimTarget) {
        Vec3 eye = player.getEyePosition();
        Vec3 look = player.getLookAngle().normalize();
        Vec3 flatFwd = new Vec3(look.x, 0.0, look.z);
        if (flatFwd.lengthSqr() < 1.0e-4) {
            float yawRad = (float) Math.toRadians(player.getYRot());
            flatFwd = new Vec3(-Mth.sin(yawRad), 0.0, Mth.cos(yawRad));
        } else {
            flatFwd = flatFwd.normalize();
        }
        Vec3 right = new Vec3(-flatFwd.z, 0.0, flatFwd.x);
        Vec3 up = new Vec3(0.0, 1.0, 0.0);

        int startIdx = HALO_SLOT_INDEX.merge(player.getUUID(), 1, Integer::sum);
        Vec3 bestFallback = null;

        for (int attempt = 0; attempt < HALO_OFFSETS.length; attempt++) {
            int idx = (attempt < 10)
                    ? Math.floorMod(startIdx + attempt, 10)
                    : attempt;
            double[] off = HALO_OFFSETS[idx];
            double jx = (level.random.nextDouble() - 0.5) * 0.28;
            double jy = (level.random.nextDouble() - 0.5) * 0.22;
            double jz = (level.random.nextDouble() - 0.5) * 0.24;

            Vec3 cand = eye
                    .add(right.scale(off[0] + jx))
                    .add(up.scale(off[1] + jy))
                    .add(flatFwd.scale(off[2] + jz));

            if (!isUnobstructedPoint(level, player, eye, cand)) {
                continue;
            }
            BlockHitResult pathClip = level.clip(new ClipContext(
                    cand, aimTarget, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
            if (pathClip.getType() == HitResult.Type.MISS
                    || pathClip.getLocation().distanceToSqr(aimTarget) < 1.0) {
                return cand;
            }
            if (bestFallback == null) {
                bestFallback = cand;
            }
        }

        if (bestFallback != null) {
            return bestFallback;
        }
        Vec3 near = eye.add(look.scale(0.55)).add(0.0, -0.08, 0.0);
        return level.noCollision(new AABB(near.x - 0.14, near.y - 0.14, near.z - 0.14,
                near.x + 0.14, near.y + 0.14, near.z + 0.14)) ? near : eye;
    }

    private static boolean isUnobstructedPoint(Level level, Player player, Vec3 eye, Vec3 cand) {
        AABB shardBox = new AABB(
                cand.x - 0.18, cand.y - 0.18, cand.z - 0.18,
                cand.x + 0.18, cand.y + 0.18, cand.z + 0.18);
        if (!level.noCollision(shardBox)) {
            return false;
        }
        BlockHitResult los = level.clip(new ClipContext(
                eye, cand, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
        return los.getType() == HitResult.Type.MISS;
    }

    private static boolean consumeMana(ServerPlayer player, float cost) {
        if (player.isCreative() || FocusMod.isWizardryLoaded()) {
            return true;
        }
        float current = FocusMana.get(player);
        if (current < cost) {
            player.displayClientMessage(Component.translatable("message.focus.low_mana", (int) Math.ceil(cost)), true);
            return false;
        }
        FocusMana.set(player, current - cost);
        return true;
    }
}

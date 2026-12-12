package com.clothlife.focus;

import net.minecraft.core.BlockPos;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.Mth;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.ThrowableProjectile;
import net.minecraft.world.entity.vehicle.MinecartTNT;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ButtonBlock;
import net.minecraft.world.level.block.PressurePlateBlock;
import net.minecraft.world.level.block.TripWireBlock;
import net.minecraft.world.level.block.WeightedPressurePlateBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.minecraftforge.fml.util.ObfuscationReflectionHelper;

import java.lang.reflect.Field;

/**
 * Arcaea-style memory glass-shard projectile:
 * <ul>
 *   <li>Manifests briefly in an unobstructed halo position around the caster while orienting toward aim.</li>
 *   <li>Dynamically steers in-flight toward the caster's live crosshair target (entity or block surface).</li>
 *   <li>Rendered via custom 3D faceted crystal meshes ({@link GlassShardRenderer}) and 3D shatter bursts
 *       ({@link FocusVfxManager}) with zero vanilla glass blocks or particles.</li>
 * </ul>
 */
public class GlassShardProjectile extends ThrowableProjectile {

    private static final EntityDataAccessor<Integer> DATA_VARIANT =
            SynchedEntityData.defineId(GlassShardProjectile.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Float> DATA_ROLL_SEED =
            SynchedEntityData.defineId(GlassShardProjectile.class, EntityDataSerializers.FLOAT);
    private static final EntityDataAccessor<Integer> DATA_LAUNCH_DELAY =
            SynchedEntityData.defineId(GlassShardProjectile.class, EntityDataSerializers.INT);

    private static final double LAUNCH_SPEED = 1.15;
    private static final double CRUISE_SPEED = 1.60;
    /** Smooth angular turn-rate caps (radians/tick) preventing chaotic whiplash & midair orbiting. */
    private static final double MAX_TARGET_TURN_RAD = 0.24;
    private static final double MAX_SKY_TURN_RAD = 0.14;
    /** Rear-hemisphere cutoff (cos(~96 deg) ≈ -0.10): release instead of snapping backward 180 deg! */
    private static final double RELEASE_DOT_THRESHOLD = -0.10;
    private static final float SHARD_DAMAGE = 4.5f;

    private static volatile boolean buttonFieldResolved = false;
    private static Field buttonArrowsCanPressField = null;

    private boolean launched = false;
    private boolean committedTerminal = false;
    private Vec3 aimDir = new Vec3(0.0, 0.0, 1.0);
    private double closestTargetDistSq = Double.POSITIVE_INFINITY;
    private double prevTargetDistSq = Double.POSITIVE_INFINITY;

    public GlassShardProjectile(EntityType<? extends GlassShardProjectile> type, Level level) {
        super(type, level);
    }

    public GlassShardProjectile(Level level, LivingEntity owner) {
        super(FocusMod.GLASS_SHARD.get(), owner, level);
        this.setVariant(level.random.nextInt(4));
        this.setRollSeed(level.random.nextFloat() * 360.0f);
    }

    @Override
    protected void defineSynchedData() {
        this.entityData.define(DATA_VARIANT, 0);
        this.entityData.define(DATA_ROLL_SEED, 0.0f);
        this.entityData.define(DATA_LAUNCH_DELAY, 4);
    }

    public int getVariant() {
        return this.entityData.get(DATA_VARIANT) & 3;
    }

    public void setVariant(int variant) {
        this.entityData.set(DATA_VARIANT, variant & 3);
    }

    public float getRollSeed() {
        return this.entityData.get(DATA_ROLL_SEED);
    }

    public void setRollSeed(float rollSeed) {
        this.entityData.set(DATA_ROLL_SEED, rollSeed);
    }

    public int getLaunchDelay() {
        return this.entityData.get(DATA_LAUNCH_DELAY);
    }

    public boolean isManifesting() {
        return this.tickCount < getLaunchDelay();
    }

    /**
     * Initializes the brief Arcaea floating manifest hover before accelerating toward the live crosshair target.
     */
    public void beginHaloManifest(Vec3 initialAimDir, int delayTicks) {
        this.entityData.set(DATA_LAUNCH_DELAY, Math.max(1, delayTicks));
        this.aimDir = initialAimDir.lengthSqr() > 1.0e-5 ? initialAimDir.normalize() : new Vec3(0.0, 0.0, 1.0);
        this.launched = false;
        this.committedTerminal = false;
        this.closestTargetDistSq = Double.POSITIVE_INFINITY;
        this.prevTargetDistSq = Double.POSITIVE_INFINITY;
        // Tiny initial velocity along aimDir so client immediately orients the sharp crystal tip toward target!
        this.setDeltaMovement(this.aimDir.scale(0.035));
        syncRotationFromVector(this.aimDir);
    }

    @Override
    protected float getGravity() {
        // Weightless crystalline flight so dynamic crosshair tracking hits exact surfaces & mobs cleanly
        return 0.0f;
    }

    @Override
    public void tick() {
        if (!this.level().isClientSide) {
            int delay = getLaunchDelay();
            Entity owner = this.getOwner();
            Player caster = (owner instanceof Player p && p.isAlive() && p.level() == this.level()) ? p : null;

            if (this.tickCount < delay) {
                // Manifest hover phase: orient tip cleanly toward caster's live crosshair while barely drifting
                if (caster != null) {
                    Vec3 liveTarget = FocusSpells.resolveLiveCrosshairTarget(this.level(), caster, FocusSpells.SHARD_TRACK_RANGE);
                    Vec3 toTarget = liveTarget.subtract(this.position());
                    if (toTarget.lengthSqr() > 1.0e-4) {
                        this.aimDir = toTarget.normalize();
                    }
                }
                this.setDeltaMovement(this.aimDir.scale(0.035));
                syncRotationFromVector(this.aimDir);
                this.hasImpulse = true;
            } else if (!this.launched) {
                // Launch burst!
                this.launched = true;
                if (caster != null) {
                    Vec3 liveTarget = FocusSpells.resolveLiveCrosshairTarget(this.level(), caster, FocusSpells.SHARD_TRACK_RANGE);
                    Vec3 toTarget = liveTarget.subtract(this.position());
                    if (toTarget.lengthSqr() > 1.0e-4) {
                        this.aimDir = toTarget.normalize();
                    }
                }
                this.setDeltaMovement(this.aimDir.scale(LAUNCH_SPEED));
                syncRotationFromVector(this.aimDir);
                this.hasImpulse = true;
            } else {
                // Dynamic live crosshair tracking in flight (orbit-proof & whip-proof!)
                Vec3 curVel = this.getDeltaMovement();
                double curSpeed = curVel.length();
                double targetSpeed = Mth.lerp(0.22, Math.max(curSpeed, LAUNCH_SPEED), CRUISE_SPEED);
                Vec3 curDir = curSpeed > 1.0e-4 ? curVel.scale(1.0 / curSpeed) : this.aimDir;

                if (caster != null && !this.committedTerminal && this.tickCount < 60) {
                    FocusSpells.LiveAimResult aim = FocusSpells.resolveLiveCrosshairAim(
                            this.level(), caster, FocusSpells.SHARD_TRACK_RANGE);

                    Vec3 steerPoint;
                    double maxTurnRad;
                    if (aim.isSkyRay()) {
                        // Open-sky guidance: steer smoothly toward a moving carrot AHEAD of this shard on the look ray
                        // (never pulling far shards backward toward a fixed 64m point!), and release cleanly after 32 ticks.
                        if (this.tickCount >= 32) {
                            this.committedTerminal = true;
                            steerPoint = null;
                        } else {
                            double along = Math.max(0.0, this.position().subtract(aim.eyePos()).dot(aim.lookDir()));
                            double carrotDist = Mth.clamp(along + 14.0, 14.0, FocusSpells.SHARD_TRACK_RANGE);
                            steerPoint = aim.eyePos().add(aim.lookDir().scale(carrotDist));
                        }
                        maxTurnRad = MAX_SKY_TURN_RAD;
                    } else {
                        // Real entity or solid block target (End Crystal, Ender Dragon, mobs, redstone blocks, etc.)
                        steerPoint = aim.targetPos();
                        maxTurnRad = MAX_TARGET_TURN_RAD;
                    }

                    if (!this.committedTerminal && steerPoint != null) {
                        Vec3 toTarget = steerPoint.subtract(this.position());
                        double distSq = toTarget.lengthSqr();
                        if (!aim.isSkyRay() && distSq < 1.25 * 1.25) {
                            // Close enough to target surface/entity: lock straight terminal vector cleanly
                            if (distSq > 1.0e-4) {
                                this.aimDir = rotateToward(curDir, toTarget.normalize(), maxTurnRad * 1.5);
                            }
                            this.committedTerminal = true;
                        } else if (distSq > 1.0e-4) {
                            Vec3 desiredDir = toTarget.normalize();
                            double alignDot = curDir.dot(desiredDir);

                            // Pass-by overshoot guard: if shard already came close to a point target and is now moving away,
                            // release gracefully instead of entering a permanent turn-radius orbit!
                            boolean passedCloseTarget = !aim.isSkyRay()
                                    && this.closestTargetDistSq < 3.4 * 3.4
                                    && this.prevTargetDistSq < 4.5 * 4.5
                                    && distSq > this.prevTargetDistSq + 0.35
                                    && distSq < 6.5 * 6.5;

                            if (alignDot < RELEASE_DOT_THRESHOLD || passedCloseTarget) {
                                // Target swung >96 deg behind current heading (camera whip or grazing near block behind shard)
                                // or shard already flew past it: glide smoothly forward instead of snapping backward!
                                this.committedTerminal = true;
                                this.aimDir = curDir;
                            } else {
                                this.aimDir = rotateToward(curDir, desiredDir, maxTurnRad);
                                if (!aim.isSkyRay()) {
                                    this.prevTargetDistSq = distSq;
                                    if (distSq < this.closestTargetDistSq) {
                                        this.closestTargetDistSq = distSq;
                                    }
                                }
                            }
                        }
                    }

                    this.setDeltaMovement(this.aimDir.scale(targetSpeed));
                    syncRotationFromVector(this.aimDir);
                    this.hasImpulse = true;
                } else {
                    // Maintain crisp straight cruise after terminal lock or caster loss
                    this.setDeltaMovement(curDir.scale(targetSpeed));
                }
            }

            if (this.tickCount > 90) {
                this.discard();
                return;
            }
        }

        // Preserve velocity across super.tick()'s built-in 0.99 air drag so cruise stays crisp
        Vec3 startPos = this.position();
        Vec3 preVel = this.getDeltaMovement();
        if (!this.level().isClientSide && this.launched && preVel.lengthSqr() > 1.0e-5) {
            // Swept arrow-parity pass-through interactions (wooden buttons, tripwire, pressure plates, fire/lava ignition)
            triggerArrowInteractiveBlocksAlongPath(startPos, startPos.add(preVel));
        }
        super.tick();
        if (!this.level().isClientSide && this.launched && this.isAlive()) {
            this.setDeltaMovement(preVel);
        }
    }

    private void triggerArrowInteractiveBlocksAlongPath(Vec3 start, Vec3 end) {
        Level level = this.level();
        // Never activate buttons/tripwires/pressure plates behind a solid wall
        BlockHitResult wallClip = level.clip(new ClipContext(
                start, end, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, this));
        Vec3 clippedEnd = wallClip.getType() == HitResult.Type.BLOCK ? wallClip.getLocation() : end;

        AABB sweep = new AABB(start, clippedEnd).inflate(0.12);
        int minX = Mth.floor(sweep.minX);
        int minY = Mth.floor(sweep.minY);
        int minZ = Mth.floor(sweep.minZ);
        int maxX = Mth.floor(sweep.maxX);
        int maxY = Mth.floor(sweep.maxY);
        int maxZ = Mth.floor(sweep.maxZ);

        BlockPos.MutableBlockPos bp = new BlockPos.MutableBlockPos();
        for (int x = minX; x <= maxX; x++) {
            for (int y = minY; y <= maxY; y++) {
                for (int z = minZ; z <= maxZ; z++) {
                    bp.set(x, y, z);
                    BlockState state = level.getBlockState(bp);
                    if (state.isAir()) continue;
                    Block block = state.getBlock();

                    // Passing through fire or lava ignites the shard just like an arrow (so it can light TNT/campfires/candles)
                    if (state.is(Blocks.FIRE) || state.is(Blocks.SOUL_FIRE) || state.is(Blocks.LAVA)) {
                        if (!this.isOnFire()) {
                            this.setSecondsOnFire(5);
                        }
                        continue;
                    }

                    // Wooden buttons (arrowsCanPress == true): vanilla ButtonBlock only checks AbstractArrow, so trigger directly!
                    if (block instanceof ButtonBlock button && canShardPressButton(state, button)) {
                        VoxelShape shape = state.getShape(level, bp);
                        AABB box = (shape.isEmpty() ? new AABB(0, 0, 0, 1, 1, 1) : shape.bounds()).move(bp).inflate(0.14);
                        if (box.contains(start) || box.contains(clippedEnd) || box.clip(start, clippedEnd).isPresent()) {
                            boolean wasPowered = state.getValue(ButtonBlock.POWERED);
                            BlockPos imm = bp.immutable();
                            button.press(state, level, imm);
                            if (!wasPowered) {
                                level.playSound(null, imm, SoundEvents.WOODEN_BUTTON_CLICK_ON, SoundSource.BLOCKS, 0.3f, 0.6f);
                                level.gameEvent(this, GameEvent.BLOCK_ACTIVATE, imm);
                            }
                        }
                        continue;
                    }

                    // Tripwire & wooden/weighted pressure plates: swept entityInside with temporary position sync
                    // because BasePressurePlateBlock.checkPressed & TripWireBlock.checkPressed re-query entities
                    // intersecting the block's trigger AABB using the entity's current position/bounding box.
                    if (block instanceof TripWireBlock
                            || block instanceof PressurePlateBlock
                            || block instanceof WeightedPressurePlateBlock) {
                        VoxelShape shape = state.getShape(level, bp);
                        AABB localBounds = shape.isEmpty() ? new AABB(0, 0, 0, 1, 0.25, 1) : shape.bounds();
                        AABB box = localBounds.move(bp).inflate(0.10);
                        if (box.contains(start) || box.contains(clippedEnd) || box.clip(start, clippedEnd).isPresent()) {
                            BlockPos imm = bp.immutable();
                            Vec3 savedPos = this.position();
                            double tx = imm.getX() + 0.5 * (localBounds.minX + localBounds.maxX);
                            double ty = imm.getY() + localBounds.minY;
                            double tz = imm.getZ() + 0.5 * (localBounds.minZ + localBounds.maxZ);
                            try {
                                this.setPos(tx, ty, tz);
                                state.entityInside(level, imm, this);
                            } finally {
                                this.setPos(savedPos.x, savedPos.y, savedPos.z);
                            }
                        }
                    }
                }
            }
        }
    }

    private static boolean canShardPressButton(BlockState state, ButtonBlock button) {
        if (!buttonFieldResolved) {
            buttonFieldResolved = true;
            try {
                buttonArrowsCanPressField = ObfuscationReflectionHelper.findField(ButtonBlock.class, "f_243959_");
            } catch (Throwable ignored) {
                buttonArrowsCanPressField = null;
            }
        }
        if (buttonArrowsCanPressField != null) {
            try {
                return buttonArrowsCanPressField.getBoolean(button);
            } catch (Throwable ignored) {
            }
        }
        return state.is(BlockTags.WOODEN_BUTTONS);
    }

    /**
     * Exact spherical interpolation (Rodrigues rotation) of unit vector {@code from} toward unit vector {@code to}
     * capped at {@code maxAngleRad}, eliminating linear-blend antipodal singularities and wild angular spikes.
     */
    private static Vec3 rotateToward(Vec3 from, Vec3 to, double maxAngleRad) {
        double dot = Mth.clamp(from.dot(to), -1.0, 1.0);
        double angle = Math.acos(dot);
        if (angle <= 1.0e-4) {
            return to;
        }
        double step = Math.min(maxAngleRad, angle * 0.55);
        if (step >= angle - 1.0e-4) {
            return to;
        }
        double sinAngle = Math.sin(angle);
        if (sinAngle < 1.0e-5) {
            return from;
        }
        double w0 = Math.sin(angle - step) / sinAngle;
        double w1 = Math.sin(step) / sinAngle;
        Vec3 res = from.scale(w0).add(to.scale(w1));
        return res.lengthSqr() > 1.0e-6 ? res.normalize() : to;
    }

    private void syncRotationFromVector(Vec3 dir) {
        double horiz = Math.sqrt(dir.x * dir.x + dir.z * dir.z);
        this.setYRot((float) (Mth.atan2(dir.x, dir.z) * (180.0 / Math.PI)));
        this.setXRot((float) (Mth.atan2(dir.y, horiz) * (180.0 / Math.PI)));
    }

    @Override
    protected boolean canHitEntity(Entity entity) {
        if (entity == this.getOwner() || entity instanceof GlassShardProjectile) {
            return false;
        }
        return super.canHitEntity(entity);
    }

    @Override
    protected void onHitBlock(BlockHitResult result) {
        // Delegates to state.onProjectileHit(...) — triggers Target Blocks, Bells, Chorus Flowers,
        // Amethyst Blocks, Big Dripleaf, Campfires/Candles/TNT (when burning), Lightning Rods, etc.
        super.onHitBlock(result);
    }

    @Override
    protected void onHitEntity(EntityHitResult result) {
        super.onHitEntity(result);
        if (!this.level().isClientSide) {
            Entity target = result.getEntity();
            Entity owner = this.getOwner();
            if (target == owner) return;

            // Projectile-tagged DamageSource (IS_PROJECTILE) matching arrows:
            // hurts EndCrystal (explodes), EnderDragonPart/EnderDragon, Boats, Minecarts, ItemFrames,
            // Paintings, ShulkerBullets, Ghast Fireballs (deflects!), and all LivingEntities.
            DamageSource src;
            if (target instanceof ArmorStand && owner instanceof Player player) {
                // Vanilla ArmorStand.hurt only allows AbstractArrow or "player" msgId
                src = this.level().damageSources().playerAttack(player);
            } else {
                src = this.level().damageSources().thrown(this, owner);
            }

            if (this.isOnFire() && target instanceof MinecartTNT tntCart) {
                tntCart.primeFuse();
            }

            if (target instanceof LivingEntity living) {
                Vec3 prevVel = living.getDeltaMovement();
                boolean hurt = living.hurt(src, SHARD_DAMAGE);
                if (hurt && this.isOnFire()) {
                    living.setSecondsOnFire(5);
                }
                // Keep zero extra knockback on mobs/players (never overwrite fireball deflection velocity!)
                living.setDeltaMovement(prevVel);
            } else {
                boolean hurt = target.hurt(src, SHARD_DAMAGE);
                if (hurt && this.isOnFire()) {
                    target.setSecondsOnFire(5);
                }
            }
        }
    }

    @Override
    protected void onHit(HitResult result) {
        // Ignore owner self-collision during manifest/launch
        if (result instanceof EntityHitResult ehr && ehr.getEntity() == this.getOwner()) {
            return;
        }
        super.onHit(result);
        if (!this.level().isClientSide && this.level() instanceof ServerLevel sl) {
            Vec3 hitPos = result.getLocation();
            Vec3 vel = this.getDeltaMovement();
            FocusNetwork.broadcastNear(sl, hitPos.x, hitPos.y, hitPos.z, 64.0,
                    new FocusNetwork.GlassShardImpact(
                            hitPos.x, hitPos.y, hitPos.z,
                            vel.x, vel.y, vel.z,
                            this.getVariant()));
            sl.playSound(null, hitPos.x, hitPos.y, hitPos.z,
                    SoundEvents.AMETHYST_CLUSTER_BREAK, SoundSource.PLAYERS, 0.55f,
                    1.50f + sl.random.nextFloat() * 0.25f);
            sl.playSound(null, hitPos.x, hitPos.y, hitPos.z,
                    SoundEvents.GLASS_BREAK, SoundSource.PLAYERS, 0.24f, 1.88f);
            this.discard();
        }
    }
}

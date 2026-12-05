package me.server.fusiontable;

import it.unimi.dsi.fastutil.objects.Object2IntMap;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.UseItemCallback;
import net.minecraft.core.Holder;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LightningBolt;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

import java.util.*;

/**
 * Makes fused enchantments actually do something on weapons that don't get them in vanilla:
 *  - Riptide: right-click a mace or sword while in water or rain.
 *  - Channeling: lightning on hit (melee or arrows) in rain/thunder.
 *  - Loyalty: arrows shot from a bow/crossbow fly back to the shooter.
 */
public final class WeaponEffects {
    private WeaponEffects() {}

    private static final Map<UUID, Long> RIPTIDE_LAST = new HashMap<>();
    private static final Map<UUID, Long> CHANNEL_LAST = new HashMap<>();
    private static final Map<UUID, Shot> SHOTS = new HashMap<>();

    private static final class Shot {
        final Entity arrow;
        final UUID owner;
        final int loyalty;
        final int channeling;
        final boolean noRefund; // infinity or multishot: never hand an arrow back after a hit
        Vec3 last;
        int still;
        int near;
        boolean returning;
        boolean hit;

        Shot(Entity arrow, UUID owner, int loyalty, int channeling, boolean noRefund) {
            this.arrow = arrow;
            this.owner = owner;
            this.loyalty = loyalty;
            this.channeling = channeling;
            this.noRefund = noRefund;
        }
    }

    public static void register() {
        UseItemCallback.EVENT.register(WeaponEffects::onUse);
        ServerLivingEntityEvents.AFTER_DAMAGE.register(WeaponEffects::afterDamage);
        ServerEntityEvents.ENTITY_LOAD.register(WeaponEffects::onLoad);
        ServerTickEvents.END_SERVER_TICK.register(WeaponEffects::tick);
    }

    static int level(ItemStack s, ResourceKey<Enchantment> key) {
        if (s == null || s.isEmpty()) return 0;
        for (Object2IntMap.Entry<Holder<Enchantment>> e : s.getEnchantments().entrySet()) {
            if (e.getKey().is(key)) return e.getIntValue();
        }
        return 0;
    }

    // ---------------- Riptide (right-click mace / sword) ----------------

    private static InteractionResult onUse(Player player, Level world, InteractionHand hand) {
        if (world.isClientSide() || !(player instanceof ServerPlayer sp)) return InteractionResult.PASS;

        ItemStack stack = sp.getItemInHand(hand);
        String cls = FusionRules.weaponClass(stack);
        if (!"mace".equals(cls) && !"sword".equals(cls)) return InteractionResult.PASS;

        int lvl = level(stack, Enchantments.RIPTIDE);
        if (lvl <= 0) return InteractionResult.PASS;
        if (!sp.isInWaterOrRain()) return InteractionResult.PASS;

        long now = world.getGameTime();
        Long last = RIPTIDE_LAST.get(sp.getUUID());
        if (last != null && now - last < 20) return InteractionResult.PASS;
        RIPTIDE_LAST.put(sp.getUUID(), now);

        float strength = 3.0F * ((1.0F + lvl) / 4.0F);
        float yaw = sp.getYRot();
        float pitch = sp.getXRot();
        float x = -Mth.sin(yaw * 0.017453292F) * Mth.cos(pitch * 0.017453292F);
        float y = -Mth.sin(pitch * 0.017453292F);
        float z = Mth.cos(yaw * 0.017453292F) * Mth.cos(pitch * 0.017453292F);
        float len = Mth.sqrt(x * x + y * y + z * z);
        if (len < 1.0E-4F) return InteractionResult.PASS;
        x *= strength / len;
        y *= strength / len;
        z *= strength / len;

        sp.push(x, y, z);
        sp.hurtMarked = true;
        sp.startAutoSpinAttack(20, 8.0F, stack);
        if (sp.onGround()) sp.move(MoverType.SELF, new Vec3(0.0, 1.1999999, 0.0));

        Object raw = lvl >= 3 ? SoundEvents.TRIDENT_RIPTIDE_3
                : lvl == 2 ? SoundEvents.TRIDENT_RIPTIDE_2 : SoundEvents.TRIDENT_RIPTIDE_1;
        world.playSound(null, sp, FusionTableMod.sound(raw), SoundSource.PLAYERS, 1.0F, 1.0F);

        stack.hurtAndBreak(1, sp, hand == InteractionHand.MAIN_HAND ? EquipmentSlot.MAINHAND : EquipmentSlot.OFFHAND);
        return InteractionResult.SUCCESS_SERVER;
    }

    // ---------------- Arrow tracking (Loyalty + Channeling on bows) ----------------

    private static ItemStack rangedWeapon(ServerPlayer sp) {
        for (ItemStack s : new ItemStack[]{sp.getMainHandItem(), sp.getOffhandItem()}) {
            String c = FusionRules.weaponClass(s);
            if (("bow".equals(c) || "crossbow".equals(c))
                    && (level(s, Enchantments.LOYALTY) > 0 || level(s, Enchantments.CHANNELING) > 0)) {
                return s;
            }
        }
        return null;
    }

    private static void onLoad(Entity e, ServerLevel world) {
        if (e.tickCount != 0) return;
        if (e.getType() != EntityType.ARROW && e.getType() != EntityType.SPECTRAL_ARROW) return;
        if (!(e instanceof Projectile pr) || !(pr.getOwner() instanceof ServerPlayer sp)) return;

        ItemStack w = rangedWeapon(sp);
        if (w == null) return;
        boolean noRefund = level(w, Enchantments.INFINITY) > 0 || level(w, Enchantments.MULTISHOT) > 0;
        SHOTS.put(e.getUUID(), new Shot(e, sp.getUUID(),
                level(w, Enchantments.LOYALTY), level(w, Enchantments.CHANNELING), noRefund));
    }

    private static void tick(MinecraftServer server) {
        if (SHOTS.isEmpty()) return;
        Iterator<Shot> it = SHOTS.values().iterator();
        while (it.hasNext()) {
            Shot s = it.next();
            Entity a = s.arrow;
            ServerPlayer owner = server.getPlayerList().getPlayer(s.owner);

            if (a.isRemoved()) {
                // Arrow vanished after hitting something (not picked up): hand one back.
                if (s.loyalty > 0 && s.hit && !s.returning && !s.noRefund
                        && owner != null && !owner.hasInfiniteMaterials()) {
                    ItemStack r = new ItemStack(Items.ARROW);
                    if (!owner.getInventory().add(r)) owner.drop(r, false);
                }
                it.remove();
                continue;
            }
            if (s.loyalty <= 0) continue;

            if (owner == null || owner.isDeadOrDying() || owner.level() != a.level()) {
                if (s.returning) release(a);
                it.remove();
                continue;
            }

            if (!s.returning) {
                Vec3 p = a.position();
                if (a.tickCount > 4 && s.last != null && p.distanceToSqr(s.last) < 1.0E-4) s.still++;
                else s.still = 0;
                s.last = p;
                if (s.still >= 3) {
                    s.returning = true;
                    a.noPhysics = true;
                    a.setNoGravity(true);
                }
                continue;
            }

            Vec3 to = owner.getEyePosition().subtract(a.position());
            double dist = to.length();
            if (dist < 1.5) {
                a.playerTouch(owner);
                if (!a.isRemoved() && ++s.near > 20) {
                    // couldn't be picked up (full inventory / creative-only arrow): let it fall normally
                    release(a);
                    it.remove();
                }
                continue;
            }
            a.setDeltaMovement(to.normalize().scale(Math.min(dist, 0.8 + 0.4 * s.loyalty)));
            a.hurtMarked = true;
        }
    }

    private static void release(Entity a) {
        a.noPhysics = false;
        a.setNoGravity(false);
    }

    // ---------------- Channeling + hit bookkeeping ----------------

    private static void afterDamage(LivingEntity target, DamageSource src, float baseTaken, float taken, boolean blocked) {
        if (!(src.getEntity() instanceof ServerPlayer sp)) return;
        Entity direct = src.getDirectEntity();

        int channeling = 0;
        if (direct == sp) {
            channeling = level(sp.getMainHandItem(), Enchantments.CHANNELING);
        } else if (direct != null) {
            Shot shot = SHOTS.get(direct.getUUID());
            if (shot != null) {
                shot.hit = true;
                channeling = shot.channeling;
            }
        }
        if (channeling > 0) strike(sp, target);
    }

    private static void strike(ServerPlayer sp, LivingEntity target) {
        if (!(target.level() instanceof ServerLevel lvl)) return;
        FusionConfig c = FusionTableMod.CONFIG;
        boolean weather = c.channelingNeedsThunder ? lvl.isThundering() : lvl.isRaining();
        if (!weather || !lvl.canSeeSky(target.blockPosition())) return;

        long now = lvl.getGameTime();
        Long last = CHANNEL_LAST.get(sp.getUUID());
        if (last != null && now - last < c.channelingCooldownTicks) return;
        CHANNEL_LAST.put(sp.getUUID(), now);

        LightningBolt bolt = EntityType.LIGHTNING_BOLT.create(lvl, EntitySpawnReason.TRIGGERED);
        if (bolt == null) return;
        bolt.setPos(Vec3.atBottomCenterOf(target.blockPosition()));
        bolt.setCause(sp);
        lvl.addFreshEntity(bolt);
    }
}

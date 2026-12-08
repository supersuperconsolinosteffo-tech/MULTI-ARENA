package dev.maceroulette.listener;

import dev.maceroulette.MaceRoulettePlugin;
import dev.maceroulette.core.GameState;
import dev.maceroulette.core.IsolationPolicy;
import dev.maceroulette.game.Arena;
import dev.maceroulette.game.GameManager;
import dev.maceroulette.util.RayCast;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.damage.DamageSource;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.WindCharge;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.FoodLevelChangeEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.event.entity.ProjectileLaunchEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryMoveItemEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.inventory.PrepareItemCraftEvent;
import org.bukkit.event.player.PlayerAnimationEvent;
import org.bukkit.event.player.PlayerAnimationType;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Vector;

/**
 * Combat rules, item protection and world protection - routed per arena.
 *
 * <p>Every handler starts by resolving the arena of the acting player through the authoritative
 * mapping and then validates <em>both</em> sides of the interaction: a mechanic of arena A can never
 * damage, knock back, explode, swap or otherwise affect a player or an entity of arena B. Only the
 * global lobby protection rules apply to players without an arena.</p>
 *
 * <p>Damage validation never relies on what the client shows: only the server-side participant set, the
 * active assassin and the authoritative item in hand decide whether a hit counts.</p>
 */
public final class MatchListener implements Listener {

    private final MaceRoulettePlugin plugin;

    public MatchListener(MaceRoulettePlugin plugin) {
        this.plugin = plugin;
    }

    /** Reach used for the swing test; matches the vanilla survival attack range. */
    private static final double ATTACK_REACH = 3.2;

    // ------------------------------------------------------------------ routing helpers

    /** Arena of a player, or {@code null} when they are in the main lobby. */
    private Arena arenaOf(Player player) {
        return player == null ? null : plugin.arenas().arenaOf(player).orElse(null);
    }

    /** Arena id of a player, or {@code null}. */
    private String arenaIdOf(Player player) {
        Arena arena = arenaOf(player);
        return arena == null ? null : arena.id();
    }

    /**
     * Arena that owns an entity (a clone hitbox, a display, a tracked projectile), or {@code null}.
     *
     * <p>Players resolve through the authoritative player index; every other entity resolves through
     * the world-level entity index, so routing a hit costs one map lookup and never iterates arenas.</p>
     */
    private Arena arenaOfEntity(Entity entity) {
        if (entity == null) {
            return null;
        }
        if (entity instanceof Player player) {
            return arenaOf(player);
        }
        return plugin.arenas().ownerOfEntity(entity.getUniqueId()).orElse(null);
    }

    /** Arena id that owns an entity, or {@code null} when it belongs to no arena. */
    private String arenaIdOfEntity(Entity entity) {
        Arena arena = arenaOfEntity(entity);
        return arena == null ? null : arena.id();
    }

    // ------------------------------------------------------------------ swings

    /** Mirrors every arm swing on the player's clone (strictly cosmetic). */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onSwingVisual(PlayerAnimationEvent event) {
        if (event.getAnimationType() != PlayerAnimationType.ARM_SWING) {
            return;
        }
        Arena arena = arenaOf(event.getPlayer());
        if (arena != null) {
            arena.clones().animateSwing(event.getPlayer());
        }
    }

    /**
     * Detects "the assassin hit a mirror image" from the arm swing itself of their own arena.
     *
     * <p>Only this arena's living players and this arena's clone positions are considered, so a clone
     * of another arena can never resolve a round here.</p>
     */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onSwing(PlayerAnimationEvent event) {
        if (event.getAnimationType() != PlayerAnimationType.ARM_SWING) {
            return;
        }
        Player attacker = event.getPlayer();
        Arena arena = arenaOf(attacker);
        if (arena == null) {
            return;
        }
        GameManager game = arena.game();
        if (game.state() != GameState.ATTACK || !game.isRunning()) {
            return;
        }
        if (!game.isLivingPlayer(attacker) || !game.isActiveAssassin(attacker)) {
            return;
        }
        if (!arena.items().isMace(attacker.getInventory().getItemInMainHand())) {
            return;
        }
        Location eye = attacker.getEyeLocation();
        Vector direction = eye.getDirection().normalize();
        double nearest = ATTACK_REACH;
        boolean playerInFront = false;
        for (UUID id : game.livingPlayers()) {
            Player other = Bukkit.getPlayer(id);
            if (other == null || other.equals(attacker) || !other.getWorld().equals(eye.getWorld())) {
                continue;
            }
            double d = bodyDistance(eye, direction, other.getLocation(), nearest);
            if (d >= 0) {
                playerInFront = true;
                nearest = d;
            }
        }
        if (playerInFront) {
            return; // a real player is in front: the damage event decides that hit
        }
        for (Map.Entry<UUID, Location> entry : arena.clones().cloneLocations().entrySet()) {
            Location mirror = entry.getValue();
            if (mirror == null || !eye.getWorld().equals(mirror.getWorld())) {
                continue;
            }
            double d = bodyDistance(eye, direction, mirror, nearest);
            if (d >= 0 && d <= nearest) {
                nearest = d;
                game.onCloneHit(attacker);
                return;
            }
        }
    }

    private static double bodyDistance(Location eye, Vector direction, Location feet, double maxDistance) {
        Vector[] box = RayCast.bodyBox(feet, 0.6, 1.8);
        return RayCast.boxDistance(eye.toVector(), direction, box[0], box[1], maxDistance);
    }

    // ------------------------------------------------------------------ combat

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDamageByEntity(EntityDamageByEntityEvent event) {
        Entity damager = event.getDamager();
        Entity target = event.getEntity();

        // --- clone hitboxes: an arena may only ever resolve its own clone --------------
        if (target instanceof ArmorStand stand) {
            Arena hitboxArena = arenaOfEntity(stand);
            if (hitboxArena != null) {
                event.setCancelled(true);
                if (!(damager instanceof Player attacker)) {
                    return;
                }
                Arena attackerArena = arenaOf(attacker);
                if (attackerArena == null || !attackerArena.id().equals(hitboxArena.id())) {
                    // A player of another arena (or the lobby) touched a clone that is not theirs.
                    return;
                }
                if (hitboxArena.clones().isCloneHitbox(stand)
                        && hitboxArena.game().isActiveAssassin(attacker)
                        && hitboxArena.game().state() == GameState.ATTACK
                        && hitboxArena.items().isMace(attacker.getInventory().getItemInMainHand())) {
                    hitboxArena.game().onCloneHit(attacker);
                }
                return;
            }
        }

        if (!(damager instanceof Player attacker)) {
            // Projectiles and explosions never eliminate anybody; the damage guard keeps participants
            // from dying to them. A projectile is resolved through its shooter's arena.
            Arena projectileArena = arenaOfEntity(damager);
            Arena victimArena = arenaOfEntity(target);
            if (IsolationPolicy.mustCancel(IsolationPolicy.route(
                    projectileArena == null ? null : projectileArena.id(),
                    victimArena == null ? null : victimArena.id()))) {
                event.setCancelled(true);
            }
            return;
        }

        Arena arena = arenaOf(attacker);
        if (arena == null) {
            // Not an arena player: only protect participants from outside damage.
            Arena victimArena = arenaOfEntity(target);
            if (victimArena != null && !plugin.config().allowForeignDamage) {
                event.setCancelled(true);
            }
            return;
        }

        // A player of an arena may only ever act on something of *that* arena: another arena's
        // player, a lobby player or a lobby entity is a foreign interaction, and a cross-arena hit
        // can never decide a round. `routePlayer` is the player-specific (stricter) routing rule.
        String attackerArenaId = arena.id();
        String targetArenaId = target instanceof Player victimPlayer
                ? arenaIdOf(victimPlayer)
                : arenaIdOfEntity(target);
        IsolationPolicy.Verdict verdict = IsolationPolicy.routePlayer(attackerArenaId, targetArenaId);
        if (IsolationPolicy.mustCancel(verdict)) {
            event.setCancelled(true);
            return;
        }

        GameManager game = arena.game();
        if (!game.isLivingPlayer(attacker)) {
            event.setCancelled(true); // spectators and the eliminated cannot fight
            return;
        }
        boolean victimIsLivingPlayer = target instanceof Player victim
                && game.isLivingPlayer(victim) && !victim.equals(attacker);
        dev.maceroulette.core.CombatRules.Verdict combat = dev.maceroulette.core.CombatRules.evaluate(
                new dev.maceroulette.core.CombatRules.Attack(
                        game.isActiveAssassin(attacker),
                        game.state() == GameState.ATTACK,
                        game.attemptActive(),
                        arena.items().isMace(attacker.getInventory().getItemInMainHand()),
                        victimIsLivingPlayer,
                        causeOf(event),
                        attacker.getFallDistance(),
                        attacker.isGliding(),
                        isMaceSmashDamage(event)));
        switch (combat) {
            case VALID_SMASH -> {
                event.setCancelled(true);
                game.onMaceHit(attacker, (Player) target);
            }
            case NORMAL_HIT -> {
                event.setCancelled(true);
                arena.ui().send(attacker, "round.needs-smash");
                arena.ui().sound(attacker, org.bukkit.Sound.BLOCK_NOTE_BLOCK_BASS, 0.5f, 0.7f);
            }
            case NOT_ASSASSIN -> {
                event.setCancelled(true);
                if (victimIsLivingPlayer) {
                    arena.ui().send(attacker, "round.interference");
                    arena.ui().sound(attacker, org.bukkit.Sound.BLOCK_NOTE_BLOCK_BASS, 0.6f, 0.6f);
                }
            }
            case WRONG_ITEM -> {
                event.setCancelled(true);
                arena.ui().send(attacker, "round.wrong-item");
            }
            default -> event.setCancelled(true);
        }
    }

    /** Groups a Bukkit damage cause into what the smash rule cares about. */
    private static dev.maceroulette.core.CombatRules.Cause causeOf(EntityDamageEvent event) {
        return switch (event.getCause()) {
            case ENTITY_ATTACK -> dev.maceroulette.core.CombatRules.Cause.MELEE;
            case ENTITY_SWEEP_ATTACK -> dev.maceroulette.core.CombatRules.Cause.SWEEP;
            case PROJECTILE -> dev.maceroulette.core.CombatRules.Cause.PROJECTILE;
            case ENTITY_EXPLOSION, BLOCK_EXPLOSION -> dev.maceroulette.core.CombatRules.Cause.EXPLOSION;
            default -> dev.maceroulette.core.CombatRules.Cause.ENVIRONMENTAL;
        };
    }

    /** True when the running server itself tags this hit as {@code minecraft:mace_smash}. */
    private static boolean isMaceSmashDamage(EntityDamageByEntityEvent event) {
        try {
            DamageSource source = event.getDamageSource();
            if (source == null) {
                return false;
            }
            String key = source.getDamageType().getKey().getKey();
            return key != null && key.contains("mace_smash");
        } catch (RuntimeException | LinkageError ex) {
            return false;
        }
    }

    /**
     * Cancels every kind of damage a match must not suffer: only a verified mace smash eliminates a
     * participant, so environmental damage (fall, fire, void, explosion) is cancelled for players that
     * belong to an arena.
     */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDamage(EntityDamageEvent event) {
        if (!(event.getEntity() instanceof Player player)) {
            return;
        }
        Arena arena = arenaOf(player);
        if (arena == null) {
            return; // main lobby: vanilla rules apply
        }
        if (arena.state().isInMatch()) {
            // A living participant may only leave through a verified mace smash.
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onExplosionBlocks(BlockExplodeEvent event) {
        // A block explosion (a bed, a respawn anchor) is routed through its source block: an explosion
        // that starts inside arena A must never destroy arena B's platform, and a protected block is
        // never destroyed at all.
        Optional<Arena> source = arenaOwningBlock(event.getBlock().getLocation());
        String sourceId = source.map(Arena::id).orElse(null);
        event.blockList().removeIf(block -> isProtected(block.getLocation(), null)
                || (sourceId != null && arenaOwningBlock(block.getLocation())
                        .map(owner -> !owner.id().equals(sourceId)).orElse(false)));
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onEntityExplode(EntityExplodeEvent event) {
        Arena source = arenaOfEntity(event.getEntity());
        String sourceId = source == null ? null : source.id();
        event.blockList().removeIf(block -> {
            if (isProtected(block.getLocation(), null)) {
                return true;
            }
            // An explosion caused by arena A's entity may only affect blocks of arena A.
            if (source != null) {
                Optional<Arena> owner = arenaOwningBlock(block.getLocation());
                return owner.isPresent() && !owner.get().id().equals(source.id());
            }
            return false;
        });
    }

    @EventHandler
    public void onDeath(PlayerDeathEvent event) {
        Player player = event.getEntity();
        Arena arena = arenaOf(player);
        if (arena == null) {
            return;
        }
        if (arena.state().isInMatch()) {
            arena.eliminations().handleUnexpectedDeath(player);
            event.setKeepInventory(true);
            event.getDrops().clear();
        }
    }

    @EventHandler
    public void onRespawn(PlayerRespawnEvent event) {
        Player player = event.getPlayer();
        Arena arena = arenaOf(player);
        if (arena != null && arena.state().isInMatch()) {
            Location location = arena.game().isLivingPlayer(player)
                    ? arena.platform().clampInsideArena(player.getLocation(), 1.2)
                    : arena.platform().spectatorLocation();
            if (location != null) {
                event.setRespawnLocation(location);
            }
            return;
        }
        Location lobby = plugin.arenas().mainLobbyLocation();
        if (lobby != null) {
            event.setRespawnLocation(lobby);
        } else if (plugin.lobby().isBuilt()) {
            event.setRespawnLocation(plugin.lobby().lobbyLocation());
        }
    }

    // ------------------------------------------------------------------ projectiles

    @EventHandler(ignoreCancelled = true)
    public void onProjectileLaunch(ProjectileLaunchEvent event) {
        if (!(event.getEntity().getShooter() instanceof Player player)) {
            return;
        }
        Arena arena = arenaOf(player);
        if (arena == null) {
            return;
        }
        // The projectile belongs to this arena: it may never hit anything of another one.
        arena.claimEntity(event.getEntity().getUniqueId(), "projectile");
        if (!(event.getEntity() instanceof WindCharge)) {
            return;
        }
        GameManager game = arena.game();
        if (!game.isInMatch() || !game.isActiveAssassin(player)) {
            return;
        }
        arena.ui().send(player, "round.wind-charge");
        arena.ui().sound(player, org.bukkit.Sound.ENTITY_BREEZE_WIND_BURST, 0.8f, 1.2f);
    }

    /**
     * Rejects a projectile that would cross an arena boundary.
     *
     * <p>A wind charge of arena A must never push (or be counted for) a player of arena B, so the hit is
     * cancelled and the projectile removed instead of being applied to the wrong match.</p>
     */
    @EventHandler(ignoreCancelled = true)
    public void onProjectileHit(ProjectileHitEvent event) {
        Projectile projectile = event.getEntity();
        Arena source = arenaOfEntity(projectile);
        Entity hit = event.getHitEntity();
        if (hit == null) {
            // Hit a block (or the ground): the projectile is spent either way, so the claim is dropped
            // here instead of accumulating in the entity index for every wind charge ever thrown.
            if (source != null) {
                source.releaseEntity(projectile.getUniqueId());
            }
            return;
        }
        Arena target = arenaOfEntity(hit);
        if (source == null && target == null) {
            return;
        }
        if (IsolationPolicy.mustCancel(IsolationPolicy.route(
                source == null ? null : source.id(), target == null ? null : target.id()))) {
            event.setCancelled(true);
            projectile.remove();
            if (source != null) {
                source.releaseEntity(projectile.getUniqueId());
            }
            return;
        }
        if (source != null) {
            source.releaseEntity(projectile.getUniqueId());
        }
    }

    // ------------------------------------------------------------------ items

    @EventHandler(ignoreCancelled = true)
    public void onDrop(PlayerDropItemEvent event) {
        ItemStack stack = event.getItemDrop().getItemStack();
        if (!plugin.items().isGameItem(stack)) {
            return;
        }
        event.setCancelled(true);
        Arena arena = arenaOf(event.getPlayer());
        if (arena != null) {
            arena.ui().send(event.getPlayer(),
                    plugin.items().isGameSwap(stack) ? "item.swap.drop-denied" : "round.drop-denied");
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onPickup(EntityPickupItemEvent event) {
        if (plugin.items().isGameItem(event.getItem().getItemStack())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onCraft(PrepareItemCraftEvent event) {
        ItemStack result = event.getInventory().getResult();
        if (result == null) {
            return;
        }
        if (result.getType() == Material.MACE || result.getType() == Material.WIND_CHARGE) {
            boolean inMatch = false;
            for (org.bukkit.entity.HumanEntity viewer : event.getViewers()) {
                if (viewer instanceof Player player && arenaOf(player) != null) {
                    inMatch = true;
                    break;
                }
            }
            if (inMatch) {
                event.getInventory().setResult(null);
            }
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onInventoryClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) {
            return;
        }
        InventoryType type = event.getView().getTopInventory().getType();
        boolean external = type != InventoryType.CRAFTING && type != InventoryType.PLAYER
                && type != InventoryType.WORKBENCH;
        ItemStack current = event.getCurrentItem();
        ItemStack cursor = event.getCursor();
        boolean involvesGameItem = plugin.items().isGameItem(current) || plugin.items().isGameItem(cursor);
        if (external && involvesGameItem) {
            event.setCancelled(true);
            player.updateInventory();
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onInventoryMove(InventoryMoveItemEvent event) {
        if (plugin.items().isGameItem(event.getItem())) {
            event.setCancelled(true);
        }
    }

    // ------------------------------------------------------------------ interaction & world

    @EventHandler
    public void onInteract(PlayerInteractEvent event) {
        Player player = event.getPlayer();
        ItemStack item = event.getItem();
        Arena arena = arenaOf(player);

        if (item != null && plugin.items().isJoinCompass(item)) {
            if (event.getAction() == Action.RIGHT_CLICK_AIR || event.getAction() == Action.RIGHT_CLICK_BLOCK) {
                event.setCancelled(true);
                if (arena != null) {
                    // Already in an arena: the compass is just a hint.
                    arena.ui().send(player, "arena.join.already", "arena", arena.displayName());
                    return;
                }
                plugin.menu().quickJoin(player);
            }
            return;
        }
        if (item != null && plugin.items().isGameSwap(item)) {
            boolean rightClick = event.getAction() == Action.RIGHT_CLICK_AIR
                    || event.getAction() == Action.RIGHT_CLICK_BLOCK;
            if (!rightClick) {
                return;
            }
            event.setCancelled(true);
            if (event.getHand() != org.bukkit.inventory.EquipmentSlot.HAND) {
                return;
            }
            if (arena != null) {
                arena.swaps().requestSwap(player);
            }
            return;
        }
        if (item != null && plugin.items().isGameWindCharge(item)
                && (event.getAction() == Action.RIGHT_CLICK_AIR || event.getAction() == Action.RIGHT_CLICK_BLOCK)) {
            // Vanilla's block click chain is useOn() -> PASS -> use() -> throw. Cancelling the event
            // produces InteractionResult.FAIL, which suppresses the fallback and silently eats the
            // throw, so for the armed assassin the event is left untouched.
            boolean canThrow = arena != null && arena.game().isActiveAssassin(player)
                    && arena.game().state() == GameState.ATTACK && arena.game().isLivingPlayer(player);
            if (canThrow) {
                return;
            }
            event.setCancelled(true);
            return;
        }
        if (event.getAction() == Action.PHYSICAL) {
            if (isProtected(event.getClickedBlock() != null
                    ? event.getClickedBlock().getLocation() : player.getLocation(), player)) {
                event.setCancelled(true);
            }
            return;
        }
        if (arena != null && arena.game().isParticipant(player)
                && event.getAction() == Action.RIGHT_CLICK_BLOCK) {
            event.setCancelled(true);
            return;
        }
        if (event.getAction() == Action.LEFT_CLICK_BLOCK && isProtected(player.getLocation(), player)) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onInteractEntity(PlayerInteractEntityEvent event) {
        Player player = event.getPlayer();
        ItemStack hand = player.getInventory().getItemInMainHand();
        if (plugin.items().isGameSwap(hand)) {
            event.setCancelled(true);
            if (event.getHand() == org.bukkit.inventory.EquipmentSlot.HAND) {
                Arena arena = arenaOf(player);
                if (arena != null) {
                    arena.swaps().requestSwap(player);
                }
            }
            return;
        }
        Arena entityArena = arenaOfEntity(event.getRightClicked());
        if (entityArena != null) {
            // A clone hitbox / display of some arena: right-clicking it behaves like right-clicking air,
            // and a player of another arena cannot even interact with it.
            event.setCancelled(true);
            return;
        }
        if (plugin.arenas().ownerOfEntity(event.getRightClicked().getUniqueId()).isPresent()) {
            event.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onBlockBreak(BlockBreakEvent event) {
        if (isProtected(event.getBlock().getLocation(), event.getPlayer())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onBlockPlace(BlockPlaceEvent event) {
        if (isProtected(event.getBlock().getLocation(), event.getPlayer())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onFood(FoodLevelChangeEvent event) {
        if (event.getEntity() instanceof Player player && arenaOf(player) != null) {
            event.setCancelled(true);
        }
    }

    /** Active arena that owns the location (inside its footprint), if any. */
    private Optional<Arena> arenaOwningBlock(Location location) {
        for (Arena arena : plugin.arenas().arenas()) {
            if (arena.isEnabled() && arena.platform().isInsideArenaColumns(location)) {
                return Optional.of(arena);
            }
        }
        return Optional.empty();
    }

    /**
     * True when {@code player} may not modify a block at {@code location}.
     *
     * <p>Two independent reasons, and both matter for isolation:</p>
     * <ol>
     *   <li><b>the place is protected</b> - the lobby, the main lobby, or a built arena footprint.
     *       This is the rule that also applies to players without an arena;</li>
     *   <li><b>the actor is foreign to that place</b> - a participant of arena A standing in arena B's
     *       footprint (the arenas are only guaranteed to be 34 blocks apart, so the volumes can touch)
     *       must not be able to break or place a block inside B. Without this second rule, protecting
     *       an arena only stopped the players who were <em>inside</em> it; anybody else who walked into
     *       the footprint could edit another match's blocks, and the reset of B would then have to undo
     *       an edit nobody journaled. The check is deliberately independent of
     *       {@code arena.protect}: it is the cross-arena guarantee, not a cosmetic option.</li>
     * </ol>
     *
     * <p>Passing a {@code null} actor asks only the first question - used by the explosion handlers,
     * which have already routed the explosion to its owning arena.</p>
     *
     * @see #usesForeignArenaBlocks(Player, Location)
     */
    private boolean isProtected(Location location, Player actor) {
        if (location == null) {
            return false;
        }
        if (plugin.config().protectArena) {
            if (plugin.lobby().isInLobby(location)) {
                return true;
            }
            if (plugin.config().protectMainLobby && plugin.arenas().isInMainLobby(location)) {
                return true;
            }
            Optional<Arena> arena = arenaOwningBlock(location);
            if (arena.isPresent()
                    && (arena.get().state().isInMatch() || arena.get().platform().isBuilt())) {
                return true;
            }
        }
        return usesForeignArenaBlocks(actor, location);
    }

    /**
     * True when the player acts on a block that belongs to an arena other than their own - or, for a
     * player without an arena, on a block that belongs to any enabled arena.
     */
    private boolean usesForeignArenaBlocks(Player player, Location location) {
        if (player == null || location == null || location.getWorld() == null) {
            return false;
        }
        Arena own = arenaOf(player);
        if (own != null) {
            return arenaOwningBlock(location)
                    .map(owner -> !owner.id().equals(own.id()))
                    .orElse(false);
        }
        // A player without an arena (main lobby, an administrator) may not edit any arena's footprint
        // either: two players, one per arena, could otherwise fight over the same block.
        return arenaOwningBlock(location).isPresent();
    }
}

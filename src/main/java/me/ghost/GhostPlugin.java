package me.ghost;

import com.destroystokyo.paper.event.player.PlayerElytraBoostEvent;
import io.papermc.paper.event.player.AsyncChatEvent;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.command.*;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.block.*;
import org.bukkit.event.entity.*;
import org.bukkit.event.hanging.HangingPlaceEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.player.*;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

public class GhostPlugin extends JavaPlugin implements Listener {

    private NamespacedKey ghostKey, chestKey, elytraKey, seeKey;
    private final Set<UUID> muted = ConcurrentHashMap.newKeySet();
    private final Set<Location> placedSigns = new HashSet<>();

    @Override
    public void onEnable() {
        ghostKey = new NamespacedKey(this, "ghost");
        chestKey = new NamespacedKey(this, "chest");
        elytraKey = new NamespacedKey(this, "elytra");
        seeKey = new NamespacedKey(this, "see");
        getServer().getPluginManager().registerEvents(this, this);
        // Keeps speed and the elytra on ghosts (milk, /clear and so on)
        Bukkit.getScheduler().runTaskTimer(this, () -> {
            for (Player p : Bukkit.getOnlinePlayers()) if (isGhost(p)) apply(p);
            refreshAll(); // picks up permission changes
        }, 1L, 10L);
    }

    private boolean isGhost(Entity e) {
        return e instanceof Player && e.getPersistentDataContainer().has(ghostKey);
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (command.getName().equals("ghostsee")) {
            Player viewer = args.length > 0 ? Bukkit.getPlayerExact(args[0]) : null;
            if (viewer == null) {
                sender.sendMessage("Usage: /ghostsee <online player>");
                return true;
            }
            var data = viewer.getPersistentDataContainer();
            boolean allowed = !data.has(seeKey);
            if (allowed) data.set(seeKey, PersistentDataType.BYTE, (byte) 1);
            else data.remove(seeKey);
            refreshAll();
            sender.sendMessage(viewer.getName() + (allowed ? " can now see ghosts." : " lost ghost sight."));
            return true;
        }
        Player target = args.length > 0 ? Bukkit.getPlayerExact(args[0])
                : sender instanceof Player self ? self : null;
        if (target == null) {
            sender.sendMessage("Usage: /ghost <online player>");
            return true;
        }
        if (isGhost(target)) {
            unghost(target);
        } else {
            ghost(target);
        }
        return true;
    }

    private void ghost(Player p) {
        ItemStack chest = p.getInventory().getChestplate();
        if (chest != null && !chest.getType().isAir()) {
            p.getPersistentDataContainer().set(chestKey, PersistentDataType.BYTE_ARRAY, chest.serializeAsBytes());
        }
        p.getInventory().setChestplate(null);
        p.getPersistentDataContainer().set(ghostKey, PersistentDataType.BYTE, (byte) 1);
        apply(p);
        refresh(p);
        announce("multiplayer.player.left", p);
    }

    private void unghost(Player p) {
        var data = p.getPersistentDataContainer();
        data.remove(ghostKey);
        muted.remove(p.getUniqueId());
        p.removePotionEffect(PotionEffectType.SPEED);
        p.setCollidable(true);
        byte[] saved = data.get(chestKey, PersistentDataType.BYTE_ARRAY);
        p.getInventory().setChestplate(saved == null ? null : ItemStack.deserializeBytes(saved));
        data.remove(chestKey);
        refresh(p);
        announce("multiplayer.player.joined", p);
    }

    // Looks the same as the vanilla join/leave line
    private void announce(String key, Player p) {
        Bukkit.broadcast(Component.translatable(key, NamedTextColor.YELLOW, Component.text(p.getName())));
    }

    @EventHandler public void onQuit(PlayerQuitEvent e) {
        if (isGhost(e.getPlayer())) e.quitMessage(null);
    }

    private void apply(Player p) {
        muted.add(p.getUniqueId());
        if (p.isDead()) return;
        p.addPotionEffect(new PotionEffect(PotionEffectType.SPEED,
                PotionEffect.INFINITE_DURATION, 0, false, false, false));
        p.setCollidable(false);
        if (!isGhostElytra(p.getInventory().getChestplate())) {
            ItemStack wings = new ItemStack(Material.ELYTRA);
            ItemMeta meta = wings.getItemMeta();
            meta.setUnbreakable(true);
            meta.getPersistentDataContainer().set(elytraKey, PersistentDataType.BYTE, (byte) 1);
            wings.setItemMeta(meta);
            ItemStack old = p.getInventory().getChestplate();
            p.getInventory().setChestplate(wings);
            if (old != null && !old.getType().isAir()) {
                p.getInventory().addItem(old).values()
                        .forEach(i -> p.getWorld().dropItem(p.getLocation(), i));
            }
        }
    }

    private boolean isGhostElytra(ItemStack item) {
        return item != null && item.hasItemMeta()
                && item.getItemMeta().getPersistentDataContainer().has(elytraKey);
    }

    // Creative, spectator, /ghostsee and ghost.see can see ghosts
    private void refresh(Player subject) {
        for (Player viewer : Bukkit.getOnlinePlayers()) {
            if (viewer.equals(subject)) continue;
            boolean staff = viewer.getGameMode() == GameMode.CREATIVE
                    || viewer.getGameMode() == GameMode.SPECTATOR
                    || viewer.getPersistentDataContainer().has(seeKey)
                    || viewer.hasPermission("ghost.see");
            if (isGhost(subject) && !staff) viewer.hidePlayer(this, subject);
            else viewer.showPlayer(this, subject);
        }
    }

    private void refreshAll() {
        Bukkit.getOnlinePlayers().forEach(this::refresh);
    }

    @EventHandler public void onJoin(PlayerJoinEvent e) {
        if (isGhost(e.getPlayer())) {
            e.joinMessage(null);
            muted.add(e.getPlayer().getUniqueId());
        }
        refreshAll();
    }

    @EventHandler public void onMode(PlayerGameModeChangeEvent e) {
        Bukkit.getScheduler().runTask(this, this::refreshAll);
    }

    @EventHandler public void onRespawn(PlayerRespawnEvent e) {
        Bukkit.getScheduler().runTask(this, () -> {
            if (isGhost(e.getPlayer())) apply(e.getPlayer());
            refresh(e.getPlayer());
        });
    }

    @EventHandler public void onDeath(PlayerDeathEvent e) {
        e.getDrops().removeIf(this::isGhostElytra);
        Player killer = e.getPlayer().getKiller();
        if (isGhost(e.getPlayer()) || (killer != null && isGhost(killer))) e.deathMessage(null);
    }

    // Hide the elytra rocket and its trail too
    @EventHandler public void onBoost(PlayerElytraBoostEvent e) {
        if (!isGhost(e.getPlayer())) return;
        for (Player viewer : Bukkit.getOnlinePlayers()) {
            if (viewer.equals(e.getPlayer())) continue;
            if (!viewer.canSee(e.getPlayer())) viewer.hideEntity(this, e.getFirework());
        }
    }

    // Cannot be hit or targeted
    @EventHandler public void onHurt(EntityDamageByEntityEvent e) {
        if (isGhost(e.getEntity())) e.setCancelled(true);
    }

    @EventHandler public void onProjectile(ProjectileHitEvent e) {
        if (e.getHitEntity() != null && isGhost(e.getHitEntity())) e.setCancelled(true);
    }

    @EventHandler public void onTarget(EntityTargetLivingEntityEvent e) {
        if (e.getTarget() != null && isGhost(e.getTarget())) e.setCancelled(true);
    }

    // Placing: signs and shulker boxes only
    @EventHandler(ignoreCancelled = true) public void onPlace(BlockPlaceEvent e) {
        if (!isGhost(e.getPlayer())) return;
        Block b = e.getBlockPlaced();
        if (Tag.ALL_SIGNS.isTagged(b.getType())) placedSigns.add(b.getLocation());
        else if (!Tag.SHULKER_BOXES.isTagged(b.getType())) e.setCancelled(true);
    }

    // Breaking: shulker boxes, and signs they placed themselves
    @EventHandler public void onBreak(BlockBreakEvent e) {
        if (!isGhost(e.getPlayer())) return;
        Block b = e.getBlock();
        if (!Tag.SHULKER_BOXES.isTagged(b.getType()) && !placedSigns.contains(b.getLocation())) {
            e.setCancelled(true);
        }
    }

    // No chat, private messages or /me, and no advancement announcements
    @EventHandler public void onChat(AsyncChatEvent e) {
        if (muted.contains(e.getPlayer().getUniqueId())) e.setCancelled(true);
    }

    @EventHandler public void onChatCommand(PlayerCommandPreprocessEvent e) {
        String[] parts = e.getMessage().substring(1).split(" ");
        String cmd = parts[0].toLowerCase();
        cmd = cmd.substring(cmd.indexOf(':') + 1);
        // Nobody can message a ghost; it looks like they are offline
        if (parts.length > 1 && Set.of("msg", "tell", "w", "m", "t", "pm", "whisper", "emsg", "etell")
                .contains(cmd) && targetsGhost(e.getPlayer(), parts[1])) {
            e.setCancelled(true);
            e.getPlayer().sendMessage(Component.translatable("argument.entity.notfound.player", NamedTextColor.RED));
            return;
        }
        if (!isGhost(e.getPlayer())) return;
        if (Set.of("me", "say", "msg", "tell", "w", "r", "reply", "teammsg", "tm").contains(cmd)) {
            e.setCancelled(true);
        }
    }

    private boolean targetsGhost(Player sender, String name) {
        if (name.startsWith("@")) {
            try {
                return Bukkit.selectEntities(sender, name).stream().anyMatch(this::isGhost);
            } catch (IllegalArgumentException ex) {
                return false;
            }
        }
        Player exact = Bukkit.getPlayerExact(name);
        if (exact != null) return isGhost(exact);
        String part = name.toLowerCase();
        return Bukkit.getOnlinePlayers().stream()
                .anyMatch(p -> isGhost(p) && p.getName().toLowerCase().contains(part));
    }

    @EventHandler public void onAdvancement(PlayerAdvancementDoneEvent e) {
        if (isGhost(e.getPlayer())) e.message(null);
    }

    @EventHandler public void onEmpty(PlayerBucketEmptyEvent e) {
        if (isGhost(e.getPlayer())) e.setCancelled(true);
    }

    @EventHandler public void onFill(PlayerBucketFillEvent e) {
        if (isGhost(e.getPlayer())) e.setCancelled(true);
    }

    @EventHandler public void onIgnite(BlockIgniteEvent e) {
        if (e.getPlayer() != null && isGhost(e.getPlayer())) e.setCancelled(true);
    }

    @EventHandler public void onEntityPlace(EntityPlaceEvent e) {
        if (e.getPlayer() != null && isGhost(e.getPlayer())) e.setCancelled(true);
    }

    @EventHandler public void onHanging(HangingPlaceEvent e) {
        if (e.getPlayer() != null && isGhost(e.getPlayer())) e.setCancelled(true);
    }

    // Elytra cannot be removed or swapped out
    @EventHandler public void onClick(InventoryClickEvent e) {
        if (!isGhost(e.getWhoClicked())) return;
        boolean chestSlot = e.getClickedInventory() instanceof PlayerInventory && e.getSlot() == 38;
        if (chestSlot || isGhostElytra(e.getCurrentItem())) e.setCancelled(true);
    }

    @EventHandler public void onUse(PlayerInteractEvent e) {
        ItemStack item = e.getItem();
        if (isGhost(e.getPlayer()) && item != null
                && item.getType().getEquipmentSlot() == EquipmentSlot.CHEST) {
            e.setUseItemInHand(Event.Result.DENY);
        }
    }

    @EventHandler public void onDispense(BlockDispenseArmorEvent e) {
        if (isGhost(e.getTargetEntity())) e.setCancelled(true);
    }

    @EventHandler public void onStand(PlayerArmorStandManipulateEvent e) {
        if (isGhost(e.getPlayer())) e.setCancelled(true);
    }
}

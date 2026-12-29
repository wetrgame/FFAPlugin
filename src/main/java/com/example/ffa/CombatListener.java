package com.example.ffa;

import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;

public class CombatListener implements Listener {
    private final FFAPlugin plugin;

    public CombatListener(FFAPlugin plugin) {
        this.plugin = plugin;
    }

    @EventHandler
    public void onDamage(EntityDamageByEntityEvent event) {
        if (!(event.getEntity() instanceof Player)) return;
        Player victim = (Player) event.getEntity();
        Player attacker = null;
        if (event.getDamager() instanceof Player) attacker = (Player) event.getDamager();
        else if (event.getDamager() instanceof Projectile) {
            Projectile proj = (Projectile) event.getDamager();
            if (proj.getShooter() instanceof Player) attacker = (Player) proj.getShooter();
        }
        if (attacker == null) return;

        // Защита до принятия правил
        if (plugin.isPendingAcceptance(victim) || plugin.isPendingAcceptance(attacker)) {
            event.setCancelled(true);
            return;
        }
        // Игнор PvP
        if (plugin.isPvPDisabled(attacker, victim)) {
            event.setCancelled(true);
            return;
        }
        plugin.startCombat(attacker);
        plugin.startCombat(victim);
    }

    @EventHandler
    public void onAnyDamage(EntityDamageEvent event) {
        if (!(event.getEntity() instanceof Player)) return;
        Player player = (Player) event.getEntity();
        if (plugin.isPendingAcceptance(player)) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onMove(PlayerMoveEvent event) {
        Player player = event.getPlayer();
        if (plugin.isPendingAcceptance(player)) {
            // Блокируем движение, пока не приняты правила
            if (event.getFrom().distanceSquared(event.getTo()) > 0.01) {
                event.setTo(event.getFrom());
                player.sendMessage(plugin.getConfig().getString("messages.ffa-frozen"));
            }
        }
    }

    @EventHandler
    public void onCommand(PlayerCommandPreprocessEvent event) {
        Player player = event.getPlayer();
        String cmd = event.getMessage().toLowerCase();

        // Блокировка /fly и /god в FFA и до согласия
        if (plugin.isInCombat(player) || plugin.isPendingAcceptance(player)) {
            if (cmd.startsWith("/fly") || cmd.startsWith("/god")) {
                event.setCancelled(true);
                player.sendMessage(plugin.getConfig().getString("messages.combat-blocked"));
                return;
            }
            // Разрешённые команды в бою
            if (cmd.startsWith("/ignore ") || cmd.equals("/ignore") ||
                cmd.startsWith("/ignorepvp ") || cmd.equals("/ignorepvp") ||
                cmd.startsWith("/grief") || cmd.equals("/grief")) {
                return;
            }
            event.setCancelled(true);
            player.sendMessage(plugin.getConfig().getString("messages.combat-blocked"));
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        plugin.stopCombat(event.getPlayer());
        // Если игрок вышел до принятия правил — вернуть инвентарь
        if (plugin.isPendingAcceptance(event.getPlayer())) {
            plugin.setPendingAcceptance(event.getPlayer(), false);
            plugin.restorePlayerInventory(event.getPlayer());
        }
    }
}

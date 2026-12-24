package org.Cry_Legende.sHDeathSpectating;

import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.plugin.Plugin;
import org.bukkit.tag.DamageTypeTags;

import java.util.function.Supplier;

/**
 * Soin au kill : le joueur qui en tue un autre récupère des points de vie (section {@code soin-au-kill} de config.yml).
 * Se déclenche sur l'événement de mort, celui du jeu comme celui de la mort factice du plugin. Réglages lus à chaque mort.
 */
final class SoinAuKill implements Listener {

    private final Plugin plugin;
    private final Supplier<YamlConfiguration> config;

    SoinAuKill(Plugin plugin, Supplier<YamlConfiguration> config) {
        this.plugin = plugin;
        this.config = config;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDeath(PlayerDeathEvent event) {
        YamlConfiguration config = this.config.get();
        if (!config.getBoolean("features.soin-au-kill", false)) {
            return;
        }
        Player victime = event.getEntity();
        Player tueur = victime.getKiller();
        if (tueur == null || tueur.equals(victime)) {
            return;
        }
        if (!config.getStringList("soin-au-kill.worlds").contains(victime.getWorld().getName())) {
            return;
        }
        // La source de cette mort, et non getLastDamageCause() : le coup mortel d'une mort factice est annulé, il n'y est pas
        if (DamageTypeTags.IS_PROJECTILE.isTagged(event.getDamageSource().getDamageType())
            && !config.getBoolean("soin-au-kill.projectiles", false)) {
            return;
        }
        double soin = config.getDouble("soin-au-kill.vie", 20.0);
        if (soin <= 0) {
            return;
        }
        // Sur le fil du tueur, au tick suivant : la mort de la victime est alors finie
        tueur.getScheduler().runDelayed(plugin, tache -> {
            if (!tueur.isOnline() || tueur.isDead()) {
                return;
            }
            AttributeInstance max = tueur.getAttribute(Attribute.MAX_HEALTH);
            double plafond = max == null ? 20.0 : max.getValue();
            tueur.setHealth(Math.min(plafond, tueur.getHealth() + soin));
        }, null, 1L);
    }
}

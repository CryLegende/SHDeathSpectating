package org.Cry_Legende.sHDeathSpectating;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.Cry_Legende.socle.Variables;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Display;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.SkullMeta;
import org.bukkit.plugin.Plugin;
import org.bukkit.util.Transformation;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;

/**
 * Hologramme de mort : quelques secondes à l'endroit où un joueur meurt, le nom de la victime et celui du tueur dans un
 * text display, et au-dessus un objet (arme du tueur, tête de la victime ou objet fixe) dans un item display. Les deux
 * n'existent que chez les joueurs proches, envoyés par paquets : aucune entité sur le serveur, rien à sauvegarder ni à
 * retirer du monde. Ils se déclenchent sur l'événement de mort, celui du jeu comme celui de la mort factice du plugin.
 * Réglages lus à chaque mort (section {@code hologram} de config.yml).
 */
final class Hologram implements Listener {

    private static final MiniMessage MINI = MiniMessage.miniMessage();

    /** Ce qui est affiché pour une mort : les numéros d'entité et les joueurs qui les ont reçus. */
    private record Shown(int[] ids, List<Player> viewers) {
    }

    private final Plugin plugin;
    private final EntityPackets packets;
    private final java.util.function.Supplier<YamlConfiguration> config;
    private final Set<Shown> active = ConcurrentHashMap.newKeySet();
    private volatile boolean failureLogged;

    Hologram(Plugin plugin, EntityPackets packets, java.util.function.Supplier<YamlConfiguration> config) {
        this.plugin = plugin;
        this.packets = packets;
        this.config = config;
    }

    /** Retire tout de suite les hologrammes encore affichés (arrêt du plugin). */
    void shutdown() {
        for (Shown shown : new ArrayList<>(active)) {
            hide(shown);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDeath(PlayerDeathEvent event) {
        YamlConfiguration config = this.config.get();
        if (!config.getBoolean("features.hologram", true)) {
            return;
        }
        Player victim = event.getEntity();
        World world = victim.getWorld();
        if (!config.getStringList("hologram.worlds").contains(world.getName())) {
            return;
        }
        try {
            show(config, victim, killer(event, victim));
        } catch (Throwable e) {
            // Éléments internes du serveur changés : plus d'hologramme, la mort elle-même n'est jamais touchée
            if (!failureLogged) {
                failureLogged = true;
                plugin.getLogger().log(Level.WARNING, "Hologramme de mort impossible à envoyer : plus d'hologramme tant que le serveur n'est pas redémarré", e);
            }
        }
    }

    /**
     * Le tueur à nommer : un joueur, ou un adversaire qui porte un nom (un boss, un gardien de l'arène). Null pour un monstre ordinaire, une
     * chute, ou un joueur tué par sa propre flèche.
     */
    private static LivingEntity killer(PlayerDeathEvent event, Player victim) {
        if (victim.getKiller() != null) {
            return victim.equals(victim.getKiller()) ? null : victim.getKiller();
        }
        return event.getDamageSource().getCausingEntity() instanceof LivingEntity other && !(other instanceof Player) && other.customName() != null ? other : null;
    }

    private static String name(LivingEntity killer) {
        return killer instanceof Player player ? player.getName() : MINI.escapeTags(PlainTextComponentSerializer.plainText().serialize(killer.customName()));
    }

    private void show(YamlConfiguration config, Player victim, LivingEntity killer) {
        Location death = victim.getLocation();
        List<String> lines = new ArrayList<>();
        String unknown = config.getString("hologram.unknown-killer-placeholder", "Quelqu'un");
        for (String line : config.getStringList(killer != null ? "hologram.lines-with-killer" : "hologram.lines-without-killer")) {
            String text = line.replace("%victim%", victim.getName()).replace("%killer%", killer != null ? name(killer) : unknown);
            if (Bukkit.getPluginManager().isPluginEnabled("PlaceholderAPI")) {
                text = Variables.remplacer(victim, text);
                if (killer instanceof Player player) {
                    text = Variables.remplacer(player, text);
                }
            }
            lines.add(text);
        }
        if (lines.isEmpty()) {
            return;
        }

        ConfigurationSection textSettings = config.getConfigurationSection("hologram.text");
        double textY = death.getY() + (textSettings != null ? textSettings.getDouble("y-offset", 0.6) : 0.6);
        Location textAt = new Location(death.getWorld(), death.getX(), textY, death.getZ());
        TextDisplay text = death.getWorld().createEntity(textAt, TextDisplay.class);
        List<Component> parts = new ArrayList<>(lines.size());
        for (String line : lines) {
            parts.add(MINI.deserialize(legacyToMini(line)));
        }
        text.text(Component.join(net.kyori.adventure.text.JoinConfiguration.newlines(), parts));
        text.setDefaultBackground(false);
        text.setBackgroundColor(color(textSettings == null ? "transparent" : textSettings.getString("background-color", "transparent")));
        text.setBillboard(enumValue(Display.Billboard.class, textSettings == null ? null : textSettings.getString("billboard"), Display.Billboard.CENTER));
        text.setAlignment(enumValue(TextDisplay.TextAlignment.class, textSettings == null ? null : textSettings.getString("alignment"), TextDisplay.TextAlignment.CENTER));
        text.setShadowed(textSettings == null || textSettings.getBoolean("shadow", true));
        text.setSeeThrough(textSettings != null && textSettings.getBoolean("see-through", false));

        List<Object> spawn = new ArrayList<>(2);
        List<Integer> ids = new ArrayList<>(2);
        spawn.add(packets.spawn(text, text.getEntityId(), text.getUniqueId(), textAt.getX(), textAt.getY(), textAt.getZ(), 0f, 0f));
        ids.add(text.getEntityId());

        ItemStack stack = item(config, victim, killer);
        if (stack != null && stack.getType() != Material.AIR) {
            ConfigurationSection itemSettings = config.getConfigurationSection("hologram.item");
            double itemY = textY + (itemSettings != null ? itemSettings.getDouble("y-offset", 0.8) : 0.8);
            Location itemAt = new Location(death.getWorld(), death.getX(), itemY, death.getZ());
            ItemDisplay display = death.getWorld().createEntity(itemAt, ItemDisplay.class);
            display.setItemStack(stack);
            display.setBillboard(enumValue(Display.Billboard.class, itemSettings == null ? null : itemSettings.getString("billboard"), Display.Billboard.CENTER));
            Vector3f scale = new Vector3f((float) (itemSettings == null ? 1.0 : itemSettings.getDouble("scale.x", 1.0)),
                (float) (itemSettings == null ? 1.0 : itemSettings.getDouble("scale.y", 1.0)),
                (float) (itemSettings == null ? 1.0 : itemSettings.getDouble("scale.z", 1.0)));
            display.setTransformation(new Transformation(new Vector3f(), new AxisAngle4f(), scale, new AxisAngle4f()));
            spawn.add(packets.spawn(display, display.getEntityId(), display.getUniqueId(), itemAt.getX(), itemAt.getY(), itemAt.getZ(), 0f, 0f));
            ids.add(display.getEntityId());
        }

        double range = Math.max(1.0, config.getDouble("hologram.view-distance", 48.0));
        List<Player> viewers = new ArrayList<>();
        for (Player player : Bukkit.getOnlinePlayers()) {
            if (player.getWorld().equals(death.getWorld()) && player.getLocation().distanceSquared(death) <= range * range) {
                viewers.add(player);
            }
        }
        for (Player viewer : viewers) {
            for (Object packet : spawn) {
                packets.send(viewer, packet);
            }
        }
        Shown shown = new Shown(ids.stream().mapToInt(Integer::intValue).toArray(), viewers);
        active.add(shown);
        long ticks = Math.max(1L, config.getLong("hologram.duration", 10L) * 20L);
        Bukkit.getScheduler().runTaskLater(plugin, () -> hide(shown), ticks);
    }

    private void hide(Shown shown) {
        if (!active.remove(shown)) {
            return;
        }
        try {
            Object remove = packets.remove(shown.ids());
            for (Player viewer : shown.viewers()) {
                packets.send(viewer, remove);
            }
        } catch (RuntimeException e) {
            plugin.getLogger().log(Level.FINE, "Retrait de l'hologramme de mort", e);
        }
    }

    private ItemStack item(YamlConfiguration config, Player victim, LivingEntity killer) {
        ConfigurationSection settings = config.getConfigurationSection("hologram.item");
        if (settings == null) {
            return null;
        }
        String type = settings.getString("type", "NONE").toUpperCase(Locale.ROOT);
        switch (type) {
            case "WEAPON" -> {
                return killer != null && killer.getEquipment() != null && !killer.getEquipment().getItemInMainHand().isEmpty()
                    ? killer.getEquipment().getItemInMainHand().clone() : null;
            }
            case "VICTIM_HEAD" -> {
                ItemStack head = new ItemStack(Material.PLAYER_HEAD);
                SkullMeta meta = (SkullMeta) head.getItemMeta();
                meta.setPlayerProfile(victim.getPlayerProfile());
                head.setItemMeta(meta);
                return head;
            }
            case "CUSTOM" -> {
                ItemStack custom = settings.getItemStack("custom-item-stack");
                if (custom == null) {
                    plugin.getLogger().warning("hologram.item.type CUSTOM sans hologram.item.custom-item-stack valide : pas d'objet.");
                }
                return custom;
            }
            case "NONE" -> {
                return null;
            }
            default -> {
                plugin.getLogger().warning("hologram.item.type inconnu : " + type + " (NONE, WEAPON, VICTIM_HEAD ou CUSTOM).");
                return null;
            }
        }
    }

    private static <E extends Enum<E>> E enumValue(Class<E> type, String name, E fallback) {
        if (name == null) {
            return fallback;
        }
        try {
            return Enum.valueOf(type, name.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return fallback;
        }
    }

    /** « transparent », « R,G,B » ou « A,R,G,B ». */
    private Color color(String text) {
        Color transparent = Color.fromARGB(0, 0, 0, 0);
        if (text == null || text.isBlank() || text.trim().equalsIgnoreCase("transparent")) {
            return transparent;
        }
        String[] parts = text.split(",");
        try {
            if (parts.length == 3) {
                return Color.fromRGB(Integer.parseInt(parts[0].trim()), Integer.parseInt(parts[1].trim()), Integer.parseInt(parts[2].trim()));
            }
            if (parts.length == 4) {
                return Color.fromARGB(Integer.parseInt(parts[0].trim()), Integer.parseInt(parts[1].trim()),
                    Integer.parseInt(parts[2].trim()), Integer.parseInt(parts[3].trim()));
            }
        } catch (IllegalArgumentException e) {
            // couleur invalide : transparent, comme un fond absent
        }
        plugin.getLogger().warning("hologram.text.background-color invalide : " + text + " (transparent, R,G,B ou A,R,G,B).");
        return transparent;
    }

    /** Codes « &a », « §a » et « &#rrggbb » en balises MiniMessage, pour qu'une ligne puisse mélanger les deux écritures. */
    static String legacyToMini(String line) {
        StringBuilder out = new StringBuilder(line.length() + 16);
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if ((c == '&' || c == '§') && i + 1 < line.length()) {
                char code = Character.toLowerCase(line.charAt(i + 1));
                if (code == '#' && i + 8 <= line.length() && line.substring(i + 2, i + 8).matches("[0-9a-fA-F]{6}")) {
                    out.append("<#").append(line, i + 2, i + 8).append('>');
                    i += 7;
                    continue;
                }
                String tag = switch (code) {
                    case '0' -> "<black>";
                    case '1' -> "<dark_blue>";
                    case '2' -> "<dark_green>";
                    case '3' -> "<dark_aqua>";
                    case '4' -> "<dark_red>";
                    case '5' -> "<dark_purple>";
                    case '6' -> "<gold>";
                    case '7' -> "<gray>";
                    case '8' -> "<dark_gray>";
                    case '9' -> "<blue>";
                    case 'a' -> "<green>";
                    case 'b' -> "<aqua>";
                    case 'c' -> "<red>";
                    case 'd' -> "<light_purple>";
                    case 'e' -> "<yellow>";
                    case 'f' -> "<white>";
                    case 'l' -> "<bold>";
                    case 'o' -> "<italic>";
                    case 'n' -> "<underlined>";
                    case 'm' -> "<strikethrough>";
                    case 'k' -> "<obfuscated>";
                    case 'r' -> "<reset>";
                    default -> null;
                };
                if (tag != null) {
                    out.append(tag);
                    i++;
                    continue;
                }
            }
            out.append(c);
        }
        return out.toString();
    }
}

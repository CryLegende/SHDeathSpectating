package org.Cry_Legende.sHDeathSpectating;

import com.destroystokyo.paper.event.player.PlayerStartSpectatingEntityEvent;
import com.destroystokyo.paper.event.player.PlayerStopSpectatingEntityEvent;
import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.datacomponent.item.DeathProtection;
import io.papermc.paper.datacomponent.item.consumable.ConsumeEffect;
import io.papermc.paper.registry.RegistryAccess;
import io.papermc.paper.registry.RegistryKey;
import io.papermc.paper.registry.TypedKey;
import net.kyori.adventure.text.Component;
import org.Cry_Legende.socle.Couleurs;
import org.Cry_Legende.socle.Ecriture;
import org.Cry_Legende.socle.FichierConfig;
import org.Cry_Legende.socle.Socle;
import org.bukkit.*;
import org.bukkit.attribute.Attribute;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.damage.DamageSource;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ExperienceOrb;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityResurrectEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.event.player.PlayerToggleSneakEvent;
import org.bukkit.event.vehicle.VehicleExitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.tag.DamageTypeTags;

import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.logging.Level;

public class SHDeathSpectating extends JavaPlugin implements Listener {

    /**
     * Fil principal du serveur, relevé à l'activation. Avec les ticks de mondes en parallèle (DivineMC), les fils des
     * mondes sont aussi des fils de tick : Bukkit.isPrimaryThread() y répond vrai, il ne sert donc pas à les distinguer.
     */
    private static volatile Thread serverThread;

    /** Vrai uniquement sur le fil principal du serveur (jamais sur le fil d'un monde ou d'une région). */
    private static boolean onServerThread() {
        return Thread.currentThread() == serverThread;
    }

    // Relus par /shdeathspectating reload, lus depuis le fil principal et celui des mondes
    private volatile int spectatingDuration;
    private volatile int expLossPercentage;
    private volatile boolean hideSpectatorMenu;
    private volatile String deathTitle;
    private volatile String deathSubtitle;
    private volatile int deathTitleFadeIn;
    private volatile int deathTitleStay;
    private volatile int deathTitleFadeOut;
    private volatile String spawnCommand;
    private volatile String deathMessage;
    private volatile String commandBlockedMessage;
    private volatile Son deathSound;
    private volatile Set<String> worldWhitelist;
    // Lues et écrites aussi depuis le fil d'un monde (dégâts reçus pendant son tick), d'où les collections concurrentes.
    /** Joueurs morts, du coup mortel à leur réapparition. */
    private final Set<UUID> dead = ConcurrentHashMap.newKeySet();
    private final Map<UUID, Entity> playerAttackers = new ConcurrentHashMap<>();
    private final Map<UUID, BukkitRunnable> respawnTasks = new ConcurrentHashMap<>();
    private final Map<UUID, BukkitRunnable> cameraLockTasks = new ConcurrentHashMap<>();
    private final Map<UUID, ArmorStand> playerStands = new ConcurrentHashMap<>();
    private volatile boolean spectatorMaskFailed = false;
    // packetevents est en softdepend : chargé avant nous s'il est là, la réponse ne change plus
    private boolean packetEventsPresent;
    // Vrai le temps d'une téléportation voulue par le plugin lui-même : seules celles-là passent pour un joueur mort.
    // Par fil : l'événement de téléportation est appelé sur le fil de l'appelant, celui d'une autre région n'en profite pas.
    private final ThreadLocal<Boolean> selfTeleport = ThreadLocal.withInitial(() -> Boolean.FALSE);
    private final Map<UUID, Float> lastPlayerYaw = new ConcurrentHashMap<>();
    private final Map<UUID, Float> lastPlayerPitch = new ConcurrentHashMap<>();
    // Part du chemin que la caméra fait à chaque tick : elle s'élance en une demi-seconde au lieu de partir d'un coup
    private static final float CAMERA_PACE = 0.1f;
    private static final float CAMERA_GAIN = 0.01f;
    private final Map<UUID, Float> cameraPace = new ConcurrentHashMap<>();
    // Morts en attente du thread principal : un second coup mortel dans le même tick ne les relance pas.
    private final Set<UUID> pendingDeaths = ConcurrentHashMap.newKeySet();
    /**
     * Marque d'un joueur mort, dans ses propres données : enregistrée en même temps que son mode de jeu, elle dit toujours
     * vrai, même après un arrêt brutal. Un joueur parti pendant sa mort réapparaît à son retour.
     */
    private NamespacedKey deadKey;
    /** Joueurs partis pendant leur mort avant que la marque n'existe, lus dans spectating.yml. */
    private final Set<String> earlierDeaths = new LinkedHashSet<>();
    private boolean earlierDeathsChanged;
    private volatile YamlConfiguration messages;
    // config.yml lu par FichierConfig (complété des options nouvelles du jar, valeurs du jar par défaut)
    private volatile YamlConfiguration config = new YamlConfiguration();
    // features.spectating, lu au démarrage : la fonction demande un redémarrage pour être allumée ou éteinte
    private boolean spectatingEnabled = true;
    private Hologram hologram;

    @Override
    public void onEnable() {
        Socle.demarrer(this);
        serverThread = Thread.currentThread();
        deadKey = new NamespacedKey(this, "mort");
        try {
            config = readConfig();
        } catch (IOException | InvalidConfigurationException e) {
            getLogger().log(Level.SEVERE, "config.yml illisible, valeurs du jar utilisées : " + describe(e));
            YamlConfiguration fallback = new YamlConfiguration();
            YamlConfiguration defaults = jarFile("config.yml");
            if (defaults != null) {
                fallback.setDefaults(defaults);
            }
            config = fallback;
        }
        loadConfiguration();
        loadMessages();
        spectatingEnabled = config.getBoolean("features.spectating", true);
        if (spectatingEnabled) {
            Bukkit.getPluginManager().registerEvents(this, this);
            readEarlierDeaths();
            packetEventsPresent = Bukkit.getPluginManager().isPluginEnabled("packetevents");
        }
        enableHologram();
        Bukkit.getPluginManager().registerEvents(new SoinAuKill(this, () -> config), this);
        getLogger().info("Fonctions : mort en spectateur " + (spectatingEnabled ? "oui" : "non")
            + ", hologramme de mort " + (hologram == null ? "non" : (config.getBoolean("features.hologram", true) ? "oui" : "éteint"))
            + ", soin au kill " + (config.getBoolean("features.soin-au-kill", false) ? "oui" : "éteint") + ".");
    }

    /** Hologramme de mort : écouté dès qu'il peut être envoyé, allumé ou éteint par features.hologram (rechargeable). */
    private void enableHologram() {
        try {
            hologram = new Hologram(this, new EntityPackets(), () -> config);
            Bukkit.getPluginManager().registerEvents(hologram, this);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            hologram = null;
            getLogger().log(Level.SEVERE, "Ce serveur ne permet pas d'envoyer l'hologramme de mort par paquets : fonction éteinte.", e);
        }
    }

    @Override
    public void onDisable() {
        if (hologram != null) {
            hologram.shutdown();
        }
        if (!Bukkit.isStopping()) {
            // Plugin retiré pendant que le serveur tourne : sans caméra ni minuterie, un joueur mort resterait spectateur libre
            for (UUID id : List.copyOf(dead)) {
                Player player = Bukkit.getPlayer(id);
                if (player != null) respawnPlayer(player);
            }
        }
        // Les ArmorStand de caméra ne restent pas dans le monde. Un joueur mort à l'arrêt du serveur réapparaît à son retour.
        for (ArmorStand stand : playerStands.values()) {
            stand.eject();
            stand.remove();
        }
        playerStands.clear();
        writeEarlierDeaths();
    }

    /** Au démarrage : messages.yml, avec les valeurs du jar pour toute clé absente du fichier du serveur. */
    private void loadMessages() {
        try {
            messages = readMessages();
        } catch (IOException | InvalidConfigurationException e) {
            getLogger().log(Level.SEVERE, "messages.yml illisible, textes du jar utilisés : " + describe(e));
            YamlConfiguration fallback = new YamlConfiguration();
            YamlConfiguration defaults = jarFile("messages.yml");
            if (defaults != null) {
                fallback.setDefaults(defaults);
            }
            messages = fallback;
        }
    }

    /**
     * Lit messages.yml en mode strict (une erreur de syntaxe est levée au lieu d'être avalée), complété des options
     * nouvelles du jar, avec les valeurs du jar pour toute clé absente.
     */
    private YamlConfiguration readMessages() throws IOException, InvalidConfigurationException {
        return FichierConfig.charger(this, "messages.yml");
    }

    /**
     * Lit config.yml de la même façon. worldWhitelist est la liste des mondes du serveur : celle du jar n'y est jamais
     * ajoutée.
     */
    private YamlConfiguration readConfig() throws IOException, InvalidConfigurationException {
        return FichierConfig.charger(this, "config.yml", "worldWhitelist", "hologram.worlds", "hologram.lines-with-killer",
            "hologram.lines-without-killer", "soin-au-kill.worlds");
    }

    private YamlConfiguration jarFile(String name) {
        try (InputStreamReader defaults = new InputStreamReader(Objects.requireNonNull(getResource(name)), StandardCharsets.UTF_8)) {
            return YamlConfiguration.loadConfiguration(defaults);
        } catch (Exception e) {
            getLogger().log(Level.WARNING, name + " de référence illisible : " + e.getMessage());
            return null;
        }
    }

    /** Ce qui ne va pas dans un fichier, sans son nom : la phrase qui l'entoure le donne déjà. */
    private static String describe(Exception e) {
        return e.getCause() instanceof InvalidConfigurationException unnamed ? unnamed.getMessage() : e.getMessage();
    }

    private String message(String key, String... pairs) {
        String raw = messages.getString(key);
        String text = Couleurs.codes(raw != null ? raw : key);
        for (int i = 0; i + 1 < pairs.length; i += 2) {
            text = text.replace(pairs[i], pairs[i + 1] == null ? "" : pairs[i + 1]);
        }
        return text;
    }

    private boolean isMarkedDead(Player player) {
        return player.getPersistentDataContainer().has(deadKey) || earlierDeaths.contains(player.getUniqueId().toString());
    }

    private void markDead(Player player) {
        player.getPersistentDataContainer().set(deadKey, PersistentDataType.BOOLEAN, true);
    }

    private void clearDead(Player player) {
        player.getPersistentDataContainer().remove(deadKey);
        earlierDeathsChanged |= earlierDeaths.remove(player.getUniqueId().toString());
    }

    private Path earlierDeathsFile() {
        return getDataFolder().toPath().resolve("spectating.yml");
    }

    private void readEarlierDeaths() {
        if (Files.exists(earlierDeathsFile())) {
            YamlConfiguration file = YamlConfiguration.loadConfiguration(earlierDeathsFile().toFile());
            file.getKeys(false).stream().filter(file::getBoolean).forEach(earlierDeaths::add);
        }
    }

    /** À l'arrêt : le fichier perd ceux qui sont revenus, et disparaît avec le dernier. */
    private void writeEarlierDeaths() {
        if (!earlierDeathsChanged) return;
        try {
            if (earlierDeaths.isEmpty()) {
                Files.deleteIfExists(earlierDeathsFile());
            } else {
                Ecriture.ecrire(earlierDeathsFile(), String.join(": true\n", earlierDeaths) + ": true\n");
            }
        } catch (IOException e) {
            getLogger().log(Level.WARNING, "Impossible d'écrire spectating.yml", e);
        }
    }

    private static final String PERMISSION_RELOAD = "shdeathspectating.admin.reload";
    private static final String PERMISSION_RESPAWN = "shdeathspectating.admin.respawn";

    /** Sous-commandes que l'expéditeur a le droit d'utiliser. */
    private List<String> allowedSubcommands(CommandSender sender) {
        List<String> subs = new ArrayList<>();
        if (sender.hasPermission(PERMISSION_RELOAD)) subs.add("reload");
        if (sender.hasPermission(PERMISSION_RESPAWN)) subs.add("respawn");
        return subs;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        List<String> subs = allowedSubcommands(sender);
        if (subs.isEmpty()) {
            sender.sendMessage(message("pas-de-permission"));
            return true;
        }
        String sub = args.length > 0 ? args[0].toLowerCase(Locale.ROOT) : "";
        if (sub.equals("reload") && args.length == 1 && subs.contains("reload")) {
            reloadCommand(sender);
        } else if (sub.equals("respawn") && args.length == 2 && subs.contains("respawn")) {
            respawnCommand(sender, args[1]);
        } else {
            sender.sendMessage(message("usage-liste", "{sous-commandes}", String.join("|", subs)));
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        List<String> result = new ArrayList<>();
        if (args.length == 1) {
            String start = args[0].toLowerCase(Locale.ROOT);
            for (String sub : allowedSubcommands(sender)) {
                if (sub.startsWith(start)) result.add(sub);
            }
        } else if (args.length == 2 && args[0].equalsIgnoreCase("respawn") && sender.hasPermission(PERMISSION_RESPAWN)) {
            String start = args[1].toLowerCase(Locale.ROOT);
            for (Player online : Bukkit.getOnlinePlayers()) {
                if (online.getName().toLowerCase(Locale.ROOT).startsWith(start)) result.add(online.getName());
            }
        }
        return result;
    }

    /**
     * Relit config.yml et messages.yml. Un fichier invalide laisse l'ancienne configuration en place.
     */
    private void reloadCommand(CommandSender sender) {
        YamlConfiguration newConfig;
        try {
            newConfig = readConfig();
        } catch (IOException | InvalidConfigurationException e) {
            sender.sendMessage(message("reload-erreur", "{fichier}", "config.yml", "{erreur}", describe(e)));
            return;
        }
        YamlConfiguration newMessages;
        try {
            newMessages = readMessages();
        } catch (IOException | InvalidConfigurationException e) {
            sender.sendMessage(message("reload-erreur", "{fichier}", "messages.yml", "{erreur}", describe(e)));
            return;
        }
        boolean spectatingChanged = newConfig.getBoolean("features.spectating", true) != spectatingEnabled;
        config = newConfig;
        loadConfiguration();
        messages = newMessages;
        sender.sendMessage(message("reload-ok"));
        if (spectatingChanged) {
            sender.sendMessage(message("reload-fonction"));
        }
    }

    /**
     * Force la réapparition d'un joueur resté en état de mort (spectateur sans caméra). Refusé pour un joueur qui n'est
     * pas mort.
     */
    private void respawnCommand(CommandSender sender, String name) {
        Player target = Bukkit.getPlayerExact(name);
        if (target == null) {
            sender.sendMessage(message("joueur-introuvable", "{joueur}", name));
        } else if (dead.contains(target.getUniqueId()) || isMarkedDead(target)) {
            respawnPlayer(target);
            sender.sendMessage(message("respawn-ok", "{joueur}", target.getName()));
        } else {
            sender.sendMessage(message("respawn-pas-mort", "{joueur}", target.getName()));
        }
    }

    // Le client n'ouvre le menu spectateur que si sa propre entrée de tab-list annonce le
    // gamemode 3. On lui envoie donc une entrée corrigée juste après le passage en GM3 :
    // un paquet par mort, adressé au seul joueur mort, plutôt qu'un listener permanent sur
    // PLAYER_INFO qui taxerait tout le trafic tab-list du serveur.
    // Le gamemode serveur, la caméra et la visibilité pour les autres joueurs ne changent pas.
    private void sendMaskedGameMode(Player player) {
        if (!hideSpectatorMenu || spectatorMaskFailed) return;
        if (!packetEventsPresent) {
            spectatorMaskFailed = true;
            getLogger().warning("Masquage du menu spectateur indisponible : packetevents n'est pas installé.");
            return;
        }
        try {
            PacketEventsMask.send(player);
        } catch (Exception | LinkageError exception) {
            // En cas d'incompatibilité de version on abandonne uniquement ce masquage :
            // le blocage des téléportations, lui, reste actif.
            spectatorMaskFailed = true;
            getLogger().log(Level.WARNING, "Masquage du gamemode spectateur désactivé (incompatibilité packetevents).", exception);
        }
    }

    private void loadConfiguration() {
        FileConfiguration config = this.config;
        spectatingDuration = config.getInt("spectatingDuration", 10) * 20;
        expLossPercentage = config.getInt("expLossPercentage", 10);
        deathTitle = Couleurs.codes(config.getString("deathTitle", ""));
        deathSubtitle = Couleurs.codes(config.getString("deathSubtitle", "&8&l« &c&lVous êtes mort &8&l»"));
        deathTitleFadeIn = Math.max(0, config.getInt("deathTitleFadeIn", 10));
        deathTitleStay = Math.max(0, config.getInt("deathTitleStay", 70));
        deathTitleFadeOut = Math.max(0, config.getInt("deathTitleFadeOut", 20));
        spawnCommand = config.getString("spawnCommand", "/spawn %player%");
        deathMessage = Couleurs.codes(config.getString("deathMessage", "&7&l« &c&lSH &8&l» &cVous êtes mort&7, réapparition dans &c{time} secondes"));
        commandBlockedMessage = Couleurs.codes(config.getString("commandBlockedMessage", "&cVous ne pouvez pas exécuter de commandes en étant mort."));
        String texteSon = config.getString("deathSound", "BLOCK_NOTE_BLOCK_BASS 0.35 0.6");
        deathSound = Son.lire(texteSon);
        if (deathSound == null && !Son.muet(texteSon)) {
            getLogger().warning("deathSound invalide : " + texteSon + ", BLOCK_NOTE_BLOCK_BASS utilisé.");
            deathSound = Son.lire("BLOCK_NOTE_BLOCK_BASS 0.35 0.6");
        }
        hideSpectatorMenu = config.getBoolean("hideSpectatorMenu", true);
        worldWhitelist = new HashSet<>(config.getStringList("worldWhitelist"));
    }

    // HIGHEST : les dégâts sont jugés mortels une fois que les autres plugins ont fini de les modifier
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onEntityDamage(EntityDamageEvent event) {
        if (!(event.getEntity() instanceof Player player)) return;
        UUID playerId = player.getUniqueId();
        if (dead.contains(playerId)) {
            // Le vide et /kill blessent aussi un spectateur : sans ce refus, un joueur mort dans le vide mourrait encore à
            // chaque tick, et sa réapparition serait repoussée d'autant
            event.setCancelled(true);
            return;
        }
        if (!worldWhitelist.contains(player.getWorld().getName())) return;
        if (player.getHealth() - event.getFinalDamage() > 0) return;

        event.setCancelled(true);
        final DamageSource source = event.getDamageSource();
        if (onServerThread()) {
            resolveLethalDamage(player, source);
            return;
        }
        // Dégâts reçus pendant le tick d'un monde : la mort (gamemode, caméra, inventaire, événement de mort) passe par le fil principal
        if (!pendingDeaths.add(playerId)) return;
        Bukkit.getScheduler().runTask(this, () -> {
            pendingDeaths.remove(playerId);
            if (Bukkit.getPlayer(playerId) == player) {
                resolveLethalDamage(player, source);
            }
        });
    }

    /** Coup mortel annulé en amont : la protection de mort (totem) passe avant la mort, comme en vanilla. Fil principal. */
    private void resolveLethalDamage(Player player, DamageSource source) {
        boolean cameraReady;
        try {
            if (tryDeathProtection(player, source) || !handlePlayerDeath(player, source)) return;
            cameraReady = immobilizePlayer(player);
        } catch (RuntimeException | LinkageError e) {
            // LinkageError : une version du serveur a changé la création de ces événements, faite avant que rien ne soit retiré au joueur
            getLogger().log(Level.SEVERE, "Mort de " + player.getName() + " interrompue en cours de route, réapparition immédiate.", e);
            cameraReady = false;
        }
        if (!cameraReady) {
            // Sans caméra, le joueur resterait en spectateur libre et sans minuterie de réapparition
            respawnPlayer(player);
            return;
        }
        player.sendMessage(deathMessage.replace("{time}", String.valueOf(spectatingDuration / 20)));
        scheduleRespawnAndFollowTasks(player);
    }

    /**
     * Protection de mort vanilla, refaite ici puisque le coup mortel est annulé avant que le jeu ne la teste : objet porteur
     * du composant death_protection en main puis en main secondaire (le Totem d'immortalité, mais aussi tout objet qui
     * le reçoit), sauf pour les dégâts qui traversent l'invulnérabilité (vide, /kill). EntityResurrectEvent est appelé
     * dans tous les cas, annulé d'office sans objet, pour qu'un autre plugin puisse sauver le joueur.
     */
    private boolean tryDeathProtection(Player player, DamageSource source) {
        if (DamageTypeTags.BYPASSES_INVULNERABILITY.isTagged(source.getDamageType())) return false;

        PlayerInventory inventory = player.getInventory();
        EquipmentSlot slot = null;
        ItemStack held = null;
        DeathProtection protection = null;
        for (EquipmentSlot hand : new EquipmentSlot[]{EquipmentSlot.HAND, EquipmentSlot.OFF_HAND}) {
            ItemStack item = inventory.getItem(hand);
            if (item.getType().isAir()) continue;
            DeathProtection found = item.getData(DataComponentTypes.DEATH_PROTECTION);
            if (found != null) {
                slot = hand;
                held = item.clone();
                protection = found;
                break;
            }
        }

        EntityResurrectEvent resurrect = new EntityResurrectEvent(player, slot);
        resurrect.setCancelled(protection == null);
        Bukkit.getPluginManager().callEvent(resurrect);
        if (resurrect.isCancelled()) return false;

        if (held != null) {
            // Avant de vider la pile : une pile de zéro objet n'est plus que de l'air
            player.incrementStatistic(Statistic.USE_ITEM, held.getType());
            held.setAmount(held.getAmount() - 1);
            inventory.setItem(slot, held.isEmpty() ? null : held);
        }
        player.setHealth(1.0);
        if (protection != null) {
            for (ConsumeEffect effect : protection.deathEffects()) {
                applyDeathEffect(player, effect);
            }
        }
        player.playEffect(EntityEffect.PROTECTED_FROM_DEATH);
        return true;
    }

    /** Effets du composant death_protection ; le téléport aléatoire (fruit de chorus) n'existe pas sur le totem vanilla. */
    private static void applyDeathEffect(Player player, ConsumeEffect effect) {
        if (effect instanceof ConsumeEffect.ClearAllStatusEffects) {
            for (PotionEffect active : player.getActivePotionEffects()) {
                player.removePotionEffect(active.getType());
            }
        } else if (effect instanceof ConsumeEffect.ApplyStatusEffects apply) {
            if (ThreadLocalRandom.current().nextFloat() < apply.probability()) {
                player.addPotionEffects(apply.effects());
            }
        } else if (effect instanceof ConsumeEffect.RemoveStatusEffects remove) {
            Registry<PotionEffectType> effets = RegistryAccess.registryAccess().getRegistry(RegistryKey.MOB_EFFECT);
            for (TypedKey<PotionEffectType> cle : remove.removeEffects().values()) {
                PotionEffectType type = effets.get(cle);
                if (type != null) player.removePotionEffect(type);
            }
        } else if (effect instanceof ConsumeEffect.PlaySound sound) {
            player.getWorld().playSound(player.getLocation(), sound.sound(), SoundCategory.PLAYERS, 1.0f, 1.0f);
        }
    }

    /**
     * La mort, dans l'ordre du jeu : événement, objets, exp, statistiques, puis le mode spectateur. Faux quand un autre
     * plugin a annulé l'événement : le joueur vit et n'a rien perdu.
     */
    private boolean handlePlayerDeath(Player player, DamageSource source) {
        UUID playerId = player.getUniqueId();
        // Comme à une vraie mort : l'objet tenu au curseur et la grille de fabrication reviennent à l'inventaire,
        // donc au relevé des drops ci-dessous, au lieu de survivre à la mort
        player.closeInventory(InventoryCloseEvent.Reason.DEATH);
        dead.add(playerId);
        // Responsable du coup mortel (le tireur pour une flèche) : getKiller() le donne, la caméra se tourne vers lui
        Entity attacker = source.getCausingEntity();
        if (attacker instanceof Player attackerPlayer) {
            player.setKiller(attackerPlayer);
        }

        World world = player.getWorld();
        Location place = player.getLocation();
        PlayerInventory inventory = player.getInventory();
        PlayerDeathEvent death = createDeathEvent(player, source);
        Bukkit.getPluginManager().callEvent(death);
        if (death.isCancelled()) {
            dead.remove(playerId);
            player.setHealth(death.getReviveHealth());
            return false;
        }

        if (!death.getKeepInventory()) {
            // L'inventaire se vide avant que rien ne tombe : une erreur en route ne laisse jamais un objet en double
            ItemStack[] contents = inventory.getContents();
            ObjetsDeMort.vider(contents, death.getItemsToKeep());
            inventory.setContents(contents);
            // Un objet à garder que le joueur ne portait pas lui est donné
            inventory.addItem(death.getItemsToKeep().stream().filter(item -> item != null && !item.isEmpty()).toArray(ItemStack[]::new));

            int droppedExp = death.getDroppedExp();
            if (droppedExp > 0) {
                setTotalExperience(player, Math.max(0, player.calculateTotalExperiencePoints() - droppedExp));
                // Valeur posée avant l'apparition : les plugins qui regroupent les orbes lisent la bonne quantité
                world.spawn(place, ExperienceOrb.class, orb -> orb.setExperience(droppedExp));
            }
        }
        // Inventaire gardé compris : un plugin qui ne garde qu'une partie des objets laisse tomber les autres
        for (ItemStack drop : death.getDrops()) {
            if (drop != null && !drop.isEmpty()) {
                world.dropItemNaturally(place, drop);
            }
        }

        player.incrementStatistic(Statistic.DEATHS);
        Player killer = player.getKiller();
        if (killer != null && !killer.equals(player)) {
            killer.incrementStatistic(Statistic.PLAYER_KILLS);
        }
        // Pour la boussole de récupération
        player.setLastDeathLocation(place);

        markDead(player);
        player.setGameMode(GameMode.SPECTATOR);
        sendMaskedGameMode(player); // écrase, côté client seulement, le GM3 que setGameMode vient de diffuser
        player.sendTitle(deathTitle, deathSubtitle, deathTitleFadeIn, deathTitleStay, deathTitleFadeOut);
        Son sound = deathSound;
        if (sound != null) sound.jouer(player);
        if (attacker != null) {
            playerAttackers.put(playerId, attacker);
        }
        return true;
    }

    /**
     * L'événement de mort tel que le jeu l'enverrait : la vraie source (les autres plugins y lisent la cause et le
     * responsable), la règle keepInventory annoncée, et dans les drops tout ce que porte le joueur, sauf un objet sous
     * Malédiction de disparition, qui part avec l'inventaire sans tomber. Message vide : rien n'est annoncé dans le chat.
     */
    private PlayerDeathEvent createDeathEvent(Player player, DamageSource source) {
        boolean keepInventory = Boolean.TRUE.equals(player.getWorld().getGameRuleValue(GameRules.KEEP_INVENTORY));
        List<ItemStack> drops = new ArrayList<>();
        if (!keepInventory) {
            for (ItemStack item : player.getInventory().getContents()) {
                if (item != null && !item.isEmpty() && !item.containsEnchantment(Enchantment.VANISHING_CURSE)) {
                    drops.add(item.clone());
                }
            }
        }
        int droppedExp = keepInventory ? 0 : PerteExperience.aLacher(player.calculateTotalExperiencePoints(), expLossPercentage);
        PlayerDeathEvent death = new PlayerDeathEvent(player, source, drops, droppedExp, Component.empty(), true);
        death.setKeepInventory(keepInventory);
        death.setKeepLevel(keepInventory);
        death.setReviveHealth(player.getAttribute(Attribute.MAX_HEALTH).getValue());
        return death;
    }

    /** Pose la caméra et y attache le joueur ; faux si un autre plugin a refusé l'apparition de l'ArmorStand. */
    private boolean immobilizePlayer(Player player) {
        // 1,5 bloc au-dessus des pieds : à peu près la hauteur des yeux
        Location spawnLocation = player.getLocation().add(0, 1.5, 0);
        ArmorStand armorStand;
        try {
            // Réglée avant l'apparition : les plugins qui limitent les ArmorStand la voient déjà invisible et sans effet
            armorStand = player.getWorld().spawn(spawnLocation, ArmorStand.class, stand -> {
                // Jamais écrit sur disque : un arrêt du serveur ne laisse pas de caméra orpheline dans le monde
                stand.setPersistent(false);
                stand.setVisible(false);
                stand.setGravity(false);
                stand.setMarker(true);
                stand.setSmall(true);
            });
        } catch (IllegalArgumentException refused) {
            getLogger().warning("Caméra de mort de " + player.getName() + " refusée à l'apparition (" + refused.getMessage() + ").");
            return false;
        }
        if (!armorStand.isValid()) {
            getLogger().warning("Caméra de mort de " + player.getName() + " retirée dès l'apparition par un autre plugin.");
            return false;
        }

        armorStand.addPassenger(player);
        // Le joueur voit par l'ArmorStand : c'est elle que l'on tourne vers l'attaquant
        player.setSpectatorTarget(armorStand);
        playerStands.put(player.getUniqueId(), armorStand);
        return true;
    }

    /** Rend au joueur sa propre vue, puis retire sa caméra. */
    private void freePlayer(Player player) {
        ArmorStand armorStand = playerStands.remove(player.getUniqueId());
        if (armorStand != null) {
            // La vue d'abord : retirer la caméra d'un joueur qui regarde encore par elle laisse son écran bloqué. Le serveur ne la
            // rend ainsi qu'à un spectateur : à un joueur sorti de ce mode (staff, autre plugin), il la rend seul au tick suivant
            if (player.getGameMode() == GameMode.SPECTATOR && armorStand.equals(player.getSpectatorTarget())) {
                player.setSpectatorTarget(player);
            }
            armorStand.eject();
            armorStand.remove();
        }
    }

    private void scheduleRespawnAndFollowTasks(Player player) {
        UUID playerId = player.getUniqueId();
        BukkitRunnable respawnTask = new BukkitRunnable() {
            @Override
            public void run() {
                if (Bukkit.getPlayer(playerId) == player) {
                    respawnPlayer(player);
                }
            }
        };
        respawnTask.runTaskLater(this, spectatingDuration);
        respawnTasks.put(playerId, respawnTask);

        // Tourne pour toutes les morts, causées par une entité ou non : c'est ce verrou qui remet le joueur sur son
        // ArmorStand s'il réussit à s'en détacher.
        BukkitRunnable cameraLockTask = new BukkitRunnable() {
            private int ticks = 0;

            @Override
            public void run() {
                if (!playerStands.containsKey(playerId)) {
                    this.cancel();
                    cameraLockTasks.remove(playerId, this);
                    return;
                }
                enforceSpectatorLock(player);
                if (playerAttackers.containsKey(playerId)) {
                    followAttacker(player);
                }
                // Rappel une fois par seconde au cas où un autre plugin réémettrait
                // l'entrée de tab-list réelle du joueur pendant la mort.
                if (++ticks % 20 == 0) {
                    sendMaskedGameMode(player);
                }
            }
        };
        cameraLockTask.runTaskTimer(this, 0L, 1L);
        cameraLockTasks.put(playerId, cameraLockTask);
    }

    private void teleportSelf(Player player, Location destination) {
        selfTeleport.set(Boolean.TRUE);
        try {
            player.teleport(destination);
        } finally {
            selfTeleport.set(Boolean.FALSE);
        }
    }

    // Filet de sécurité : si une téléportation spectateur passe malgré tout (autre plugin,
    // version de serveur différente), le joueur est raccroché à sa caméra au tick suivant.
    private void enforceSpectatorLock(Player player) {
        ArmorStand armorStand = playerStands.get(player.getUniqueId());
        if (armorStand == null || !armorStand.isValid()) return;

        if (player.getGameMode() != GameMode.SPECTATOR) {
            player.setGameMode(GameMode.SPECTATOR);
            sendMaskedGameMode(player); // setGameMode vient de rediffuser le vrai GM3 au client
        }
        if (!armorStand.equals(player.getVehicle())) {
            teleportSelf(player, armorStand.getLocation());
            armorStand.addPassenger(player);
        }
        if (!armorStand.equals(player.getSpectatorTarget())) {
            player.setSpectatorTarget(armorStand);
        }
    }

    /** Tourne doucement la caméra vers le responsable de la mort. */
    private void followAttacker(Player player) {
        UUID playerId = player.getUniqueId();
        ArmorStand armorStand = playerStands.get(playerId);
        Entity attacker = playerAttackers.get(playerId);

        if (armorStand != null && armorStand.isValid() && attacker != null && attacker.isValid() && player.getWorld().equals(attacker.getWorld())) {
            Location standLocation = armorStand.getLocation();
            org.bukkit.util.Vector direction = attacker.getLocation().toVector().subtract(standLocation.toVector());
            float targetYaw = getLookAtYaw(direction);
            float targetPitch = getLookAtPitch(direction);
            float lastYaw = lastPlayerYaw.getOrDefault(playerId, standLocation.getYaw());
            float lastPitch = lastPlayerPitch.getOrDefault(playerId, standLocation.getPitch());

            // Un dixième du chemin à chaque tick, une fois lancée
            float pace = Math.min(CAMERA_PACE, cameraPace.getOrDefault(playerId, 0f) + CAMERA_GAIN);
            cameraPace.put(playerId, pace);
            float newYaw = interpolateAngle(lastYaw, targetYaw, pace);
            float newPitch = interpolateAngle(lastPitch, targetPitch, pace);
            // Rotation arrivée (moins de 0,05°) : rien à renvoyer au client, on évite une téléportation par tick
            if (Math.abs(newYaw - lastYaw) < 0.05f && Math.abs(newPitch - lastPitch) < 0.05f) return;

            lastPlayerYaw.put(playerId, newYaw);
            lastPlayerPitch.put(playerId, newPitch);
            standLocation.setYaw(newYaw);
            standLocation.setPitch(newPitch);
            armorStand.teleport(standLocation);
        }
    }

    /**
     * Fin de la mort. L'état du plugin est rendu d'abord et la commande du spawn part en dernier : si elle échoue, le joueur
     * est vivant, soigné, et peut de nouveau taper des commandes.
     */
    private void respawnPlayer(Player player) {
        UUID playerId = player.getUniqueId();
        forgetDeath(playerId);
        freePlayer(player);
        clearDead(player);

        player.setGameMode(GameMode.SURVIVAL);
        player.setWalkSpeed(0.2f);
        for (PotionEffect effect : player.getActivePotionEffects()) {
            player.removePotionEffect(effect.getType());
        }
        player.setHealth(player.getAttribute(Attribute.MAX_HEALTH).getValue());
        player.setFoodLevel(20);
        player.setSaturation(5.0F);
        player.setFireTicks(0);

        String command = spawnCommand;
        if (command != null && !command.isBlank()) {
            command = command.replace("%player%", player.getName());
            Bukkit.dispatchCommand(Bukkit.getConsoleSender(), command.startsWith("/") ? command.substring(1) : command);
        } else {
            getLogger().warning("spawnCommand est vide dans config.yml : " + player.getName() + " réapparaît au point d'apparition du monde.");
            player.teleport(player.getWorld().getSpawnLocation());
        }
    }

    /** Oublie la mort d'un joueur : ses tâches, sa cible et la rotation de sa caméra. Vrai s'il était mort. */
    private boolean forgetDeath(UUID playerId) {
        BukkitRunnable respawnTask = respawnTasks.remove(playerId);
        if (respawnTask != null) respawnTask.cancel();
        BukkitRunnable cameraLockTask = cameraLockTasks.remove(playerId);
        if (cameraLockTask != null) cameraLockTask.cancel();
        playerAttackers.remove(playerId);
        lastPlayerYaw.remove(playerId);
        lastPlayerPitch.remove(playerId);
        cameraPace.remove(playerId);
        return dead.remove(playerId);
    }

    /** Niveau, progression et total d'exp d'un coup, sans événement d'exp (comme le calcul vanilla du serveur). */
    private static void setTotalExperience(Player player, int amount) {
        player.setExperienceLevelAndProgress(amount);
        player.setTotalExperience(amount);
    }

    private float interpolateAngle(float start, float end, float factor) {
        float difference = end - start;
        while (difference < -180) difference += 360;
        while (difference > 180) difference -= 360;
        return start + difference * factor;
    }

    private float getLookAtYaw(org.bukkit.util.Vector direction) {
        return (float) Math.toDegrees(Math.atan2(-direction.getX(), direction.getZ()));
    }

    private float getLookAtPitch(org.bukkit.util.Vector direction) {
        double dxz = Math.sqrt(direction.getX() * direction.getX() + direction.getZ() * direction.getZ());
        return (float) Math.toDegrees(Math.atan2(-direction.getY(), dxz));
    }

    // ------------------------------------------------------------------ ce qu'un joueur mort ne peut pas faire

    @EventHandler
    public void onVehicleExit(VehicleExitEvent event) {
        if (event.getExited() instanceof Player && playerStands.containsKey(event.getExited().getUniqueId())) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onPlayerToggleSneak(PlayerToggleSneakEvent event) {
        if (playerStands.containsKey(event.getPlayer().getUniqueId())) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onPlayerCommandPreprocess(PlayerCommandPreprocessEvent event) {
        if (dead.contains(event.getPlayer().getUniqueId())) {
            event.setCancelled(true);
            event.getPlayer().sendMessage(commandBlockedMessage);
        }
    }

    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent event) {
        // Sa marque reste dans ses données : il réapparaît à son retour
        if (forgetDeath(event.getPlayer().getUniqueId())) {
            freePlayer(event.getPlayer());
        }
    }

    @EventHandler
    public void onPlayerJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        if (isMarkedDead(player)) {
            respawnPlayer(player);
        }
    }

    @EventHandler
    public void onPlayerInteract(PlayerInteractEvent event) {
        if (playerStands.containsKey(event.getPlayer().getUniqueId())) {
            event.setCancelled(true);
        }
    }

    /**
     * Un joueur mort reste sur sa caméra : toute téléportation qui ne vient pas du plugin est refusée (menu spectateur,
     * /spawn ou téléport d'un autre plugin). Un spectateur sur caméra n'a pas l'ArmorStand pour véhicule côté serveur,
     * on ne peut donc pas se fier à getVehicle().
     */
    @EventHandler
    public void onPlayerTeleport(PlayerTeleportEvent event) {
        if (!playerStands.containsKey(event.getPlayer().getUniqueId()) || selfTeleport.get()) return;
        event.setCancelled(true);
    }

    /** Un spectateur mort ne peut ni changer de caméra ni la quitter. */
    @EventHandler
    public void onStartSpectating(PlayerStartSpectatingEntityEvent event) {
        ArmorStand stand = playerStands.get(event.getPlayer().getUniqueId());
        if (stand != null && !stand.equals(event.getNewSpectatorTarget())) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onStopSpectating(PlayerStopSpectatingEntityEvent event) {
        ArmorStand stand = playerStands.get(event.getPlayer().getUniqueId());
        if (stand != null && stand.equals(event.getSpectatorTarget())) {
            event.setCancelled(true);
        }
    }

    // Classe séparée : chargée seulement si packetevents est présent (softdepend).
    private static final class PacketEventsMask {
        static void send(Player player) {
            com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerPlayerInfoUpdate.PlayerInfo info =
                new com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerPlayerInfoUpdate.PlayerInfo(
                    new com.github.retrooper.packetevents.protocol.player.UserProfile(player.getUniqueId(), player.getName()),
                    true, 0, com.github.retrooper.packetevents.protocol.player.GameMode.ADVENTURE, null, null);
            com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerPlayerInfoUpdate packet =
                new com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerPlayerInfoUpdate(
                    com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerPlayerInfoUpdate.Action.UPDATE_GAME_MODE, info);
            // Silencieux : ce paquet maison ne repasse pas par les listeners des autres plugins.
            com.github.retrooper.packetevents.PacketEvents.getAPI().getPlayerManager().sendPacketSilently(player, packet);
        }
    }
}

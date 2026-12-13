package org.Cry_Legende.sHDeathSpectating;

import org.Cry_Legende.sHDeathSpectating.network.DeathDatabase;
import org.Cry_Legende.sHDeathSpectating.network.NetworkDeaths;
import org.Cry_Legende.sHDeathSpectating.network.NetworkLink;
import org.Cry_Legende.sHDeathSpectating.network.ShNetworkLink;
import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.datacomponent.item.DeathProtection;
import io.papermc.paper.datacomponent.item.consumable.ConsumeEffect;
import org.bukkit.damage.DamageSource;
import org.bukkit.event.entity.EntityResurrectEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.tag.DamageTypeTags;
import com.destroystokyo.paper.event.player.PlayerStartSpectatingEntityEvent;
import com.destroystokyo.paper.event.player.PlayerStopSpectatingEntityEvent;
import net.kyori.adventure.text.Component;
import org.bukkit.*;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ExperienceOrb;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerToggleSneakEvent;
import org.bukkit.event.vehicle.VehicleExitEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.scheduler.BukkitRunnable;

import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.Duration;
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
    public static boolean onServerThread() {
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
    // Lues et écrites aussi depuis le thread d'un monde (dégâts reçus pendant son tick), d'où les collections concurrentes.
    private final Map<UUID, Location> playerLocations = new ConcurrentHashMap<>();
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
    // Morts en attente du thread principal : un second coup mortel dans le même tick ne les relance pas.
    private final Set<UUID> pendingDeaths = ConcurrentHashMap.newKeySet();
    private File spectatingFile;
    private FileConfiguration spectatingConfig;
    // Écritures de spectating.yml : numérotées pour qu'une ancienne n'écrase pas une plus récente
    private final Object saveLock = new Object();
    private long saveVersion;
    private long savedVersion;
    // Non nul seulement avec SHNetwork : l'état « mort » passe par la base partagée au lieu de spectating.yml
    private NetworkDeaths network;
    private volatile YamlConfiguration messages;
    // config.yml lu par FichierConfig (complété des options nouvelles du jar, valeurs du jar par défaut)
    private volatile YamlConfiguration config = new YamlConfiguration();
    private String networkSettingsAtStart = "";
    // features.spectating, lu au démarrage : la fonction demande un redémarrage pour être allumée ou éteinte
    private boolean spectatingEnabled = true;
    private Hologram hologram;

    @Override
    public void onEnable() {
        serverThread = Thread.currentThread();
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
        networkSettingsAtStart = networkSettings();
        loadConfiguration();
        loadMessages();
        spectatingEnabled = config.getBoolean("features.spectating", true);
        if (spectatingEnabled) {
            Bukkit.getPluginManager().registerEvents(this, this);
            createSpectatingFile();
            packetEventsPresent = Bukkit.getPluginManager().isPluginEnabled("packetevents");
            enableNetwork();
        }
        enableHologram();
        getLogger().info("Fonctions : mort en spectateur " + (spectatingEnabled ? "oui" : "non")
            + ", hologramme de mort " + (hologram == null ? "non" : (config.getBoolean("features.hologram", true) ? "oui" : "éteint")) + ".");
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
        // Les ArmorStand de camera ne doivent pas rester dans le monde apres un arret ou un rechargement
        for (ArmorStand stand : playerStands.values()) {
            stand.eject();
            stand.remove();
        }
        playerStands.clear();
        if (network != null) {
            network.stop();
        } else if (spectatingConfig != null) {
            writeSpectating(spectatingConfig.saveToString(), ++saveVersion);
        }
    }

    /**
     * Passe en mode réseau si SHNetwork est installé et 'reseau.actif' est vrai. Les classes qui touchent à SHNetwork
     * ne sont chargées qu'ici : sans lui, le plugin se comporte exactement comme avant.
     */
    private void enableNetwork() {
        YamlConfiguration config = this.config;
        if (!config.getBoolean("reseau.actif", true)) return;
        if (!Bukkit.getPluginManager().isPluginEnabled("SHNetwork")) return;
        String url = config.getString("reseau.base-de-donnees.url", "");
        if (url == null || url.isBlank()) {
            getLogger().warning("SHNetwork présent mais 'reseau.base-de-donnees' absente de config.yml : état de mort local à ce serveur.");
            return;
        }
        DeathDatabase db = null;
        try {
            NetworkLink link = ShNetworkLink.open();
            db = new DeathDatabase(url,
                config.getString("reseau.base-de-donnees.utilisateur"),
                config.getString("reseau.base-de-donnees.mot-de-passe"),
                Math.max(250, config.getInt("reseau.base-de-donnees.delai-ms", 3000)));
            db.createTable();
            Duration wait = Duration.ofSeconds(Math.max(1, config.getInt("reseau.attente-max-secondes", 10)));
            long syncWait = Math.max(1, config.getInt("reseau.attente-synchro-secondes", 15)) * 20L;
            NetworkDeaths net = new NetworkDeaths(this, db, link, wait, syncWait, this::onNetworkArrival);
            net.start();
            network = net;
            getLogger().info("SHNetwork détecté : l'état de mort est partagé entre les serveurs (base partagée).");
        } catch (Exception | LinkageError e) {
            if (db != null) db.close();
            getLogger().log(Level.SEVERE, "SHNetwork présent mais inutilisable, état de mort local à ce serveur : " + e);
        }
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
            "hologram.lines-without-killer");
    }

    private YamlConfiguration jarFile(String name) {
        try (InputStreamReader defaults = new InputStreamReader(Objects.requireNonNull(getResource(name)), StandardCharsets.UTF_8)) {
            return YamlConfiguration.loadConfiguration(defaults);
        } catch (Exception e) {
            getLogger().log(Level.WARNING, name + " de référence illisible : " + e.getMessage());
            return null;
        }
    }

    /** Cause d'une erreur de lecture sur une seule ligne (sans le nom du fichier ajouté par FichierConfig). */
    private static String describe(Exception e) {
        Throwable cause = e instanceof InvalidConfigurationException && e.getCause() instanceof InvalidConfigurationException
            ? e.getCause() : e;
        String text = cause.getMessage() == null ? cause.getClass().getSimpleName() : cause.getMessage();
        text = text.replaceAll("\\s*\\R\\s*", " ").trim();
        return text.length() > 240 ? text.substring(0, 240) + "..." : text;
    }

    private String message(String key, String... pairs) {
        String raw = messages.getString(key);
        String text = ChatColor.translateAlternateColorCodes('&', raw != null ? raw : key);
        for (int i = 0; i + 1 < pairs.length; i += 2) {
            text = text.replace(pairs[i], pairs[i + 1] == null ? "" : pairs[i + 1]);
        }
        return text;
    }

    /** Mort enregistrée : en base avec SHNetwork, sinon dans spectating.yml. */
    private void markDead(UUID playerId) {
        if (network != null) {
            network.markDead(playerId);
            return;
        }
        spectatingConfig.set(playerId.toString(), true);
        saveSpectatingConfig();
    }

    /** Réapparition enregistrée : en base avec SHNetwork, sinon dans spectating.yml. */
    private void clearDead(UUID playerId) {
        if (network != null) {
            network.clear(playerId);
            return;
        }
        spectatingConfig.set(playerId.toString(), null);
        saveSpectatingConfig();
    }

    /**
     * Joueur qui se connecte en mode réseau, une fois la base lue : réapparition s'il est parti mort d'un serveur.
     * Base injoignable (dead nul) : on retombe sur spectating.yml comme avant le mode réseau.
     */
    private void onNetworkArrival(Player player, Boolean dead) {
        boolean wasDead = dead != null ? dead : spectatingConfig.getBoolean(player.getUniqueId().toString());
        if (wasDead) {
            respawnPlayer(player);
        }
    }

    private static final String PERMISSION_IMPORT = "shdeathspectating.admin.import";
    private static final String PERMISSION_RELOAD = "shdeathspectating.admin.reload";
    private static final String PERMISSION_RESPAWN = "shdeathspectating.admin.respawn";

    /** Sous-commandes que l'expéditeur a le droit d'utiliser. */
    private List<String> allowedSubcommands(CommandSender sender) {
        List<String> subs = new ArrayList<>();
        if (sender.hasPermission(PERMISSION_IMPORT)) subs.add("import");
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
        if (sub.equals("import") && args.length == 1 && subs.contains("import")) {
            importDeaths(sender);
        } else if (sub.equals("reload") && args.length == 1 && subs.contains("reload")) {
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

    private void importDeaths(CommandSender sender) {
        if (network == null) {
            sender.sendMessage(message("import-inactif"));
            return;
        }
        // spectating.yml est lu ici, sur le fil principal ; l'écriture en base se fait ailleurs
        List<UUID> dead = new ArrayList<>();
        for (String key : spectatingConfig.getKeys(false)) {
            if (!spectatingConfig.getBoolean(key)) continue;
            try {
                dead.add(UUID.fromString(key));
            } catch (IllegalArgumentException ignored) {
                // clé qui n'est pas un joueur
            }
        }
        network.importDead(dead).thenAccept(created -> Bukkit.getScheduler().runTask(this, () -> {
            if (created < 0) {
                sender.sendMessage(message("import-erreur"));
            } else {
                sender.sendMessage(message("import-termine")
                    .replace("{lus}", String.valueOf(dead.size())).replace("{crees}", String.valueOf(created)));
            }
        }));
    }

    /** Contenu de la section 'reseau' du config.yml, pour savoir si elle a changé depuis le démarrage. */
    private String networkSettings() {
        ConfigurationSection section = config.getConfigurationSection("reseau");
        return section == null ? "" : section.getValues(true).toString();
    }

    /**
     * Relit config.yml et messages.yml. Un fichier invalide laisse l'ancienne configuration en place. spectating.yml
     * (données) et la section 'reseau' (connexion à la base) ne sont pas relus.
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
        if (!networkSettings().equals(networkSettingsAtStart)) {
            sender.sendMessage(message("reload-reseau"));
        }
    }

    /**
     * Force la réapparition d'un joueur resté en état de mort (spectateur sans caméra, mort d'un autre serveur, synchronisation
     * perdue). Refusé pour un joueur qui n'est pas mort.
     */
    private void respawnCommand(CommandSender sender, String name) {
        Player target = Bukkit.getPlayerExact(name);
        if (target == null) {
            sender.sendMessage(message("joueur-introuvable", "{joueur}", name));
            return;
        }
        UUID id = target.getUniqueId();
        boolean dead = playerStands.containsKey(id) || playerLocations.containsKey(id)
            || respawnTasks.containsKey(id) || (network == null && spectatingConfig.getBoolean(id.toString()));
        if (dead) {
            forceRespawn(sender, target);
        } else if (network != null) {
            // l'état de mort est en base : lu hors du fil principal
            network.isDead(id).thenAccept(inBase -> Bukkit.getScheduler().runTask(this, () -> {
                if (Boolean.TRUE.equals(inBase)) {
                    forceRespawn(sender, target);
                } else {
                    sender.sendMessage(message("respawn-pas-mort", "{joueur}", target.getName()));
                }
            }));
        } else {
            sender.sendMessage(message("respawn-pas-mort", "{joueur}", target.getName()));
        }
    }

    private void forceRespawn(CommandSender sender, Player target) {
        if (!target.isOnline()) return;
        BukkitRunnable pending = respawnTasks.remove(target.getUniqueId());
        if (pending != null) pending.cancel();
        respawnPlayer(target);
        sender.sendMessage(message("respawn-ok", "{joueur}", target.getName()));
    }

    // Le client n'ouvre le menu spectateur que si sa propre entrée de tab-list annonce le
    // gamemode 3. On lui envoie donc une entrée corrigée juste après le passage en GM3 :
    // un paquet par mort, adressé au seul joueur mort, plutôt qu'un listener permanent sur
    // PLAYER_INFO qui taxerait tout le trafic tab-list du serveur (TAB, vanish, etc.).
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
        deathTitle = ChatColor.translateAlternateColorCodes('&', config.getString("deathTitle", ""));
        deathSubtitle = ChatColor.translateAlternateColorCodes('&', config.getString("deathSubtitle", "&8&l« &c&lVous êtes mort &8&l»"));
        deathTitleFadeIn = Math.max(0, config.getInt("deathTitleFadeIn", 10));
        deathTitleStay = Math.max(0, config.getInt("deathTitleStay", 70));
        deathTitleFadeOut = Math.max(0, config.getInt("deathTitleFadeOut", 20));
        spawnCommand = config.getString("spawnCommand", "/spawn %player%");
        deathMessage = ChatColor.translateAlternateColorCodes('&', config.getString("deathMessage", "&7&l« &c&lSH &8&l» &cVous êtes morts&7, réapparition dans &c{time} secondes"));
        commandBlockedMessage = ChatColor.translateAlternateColorCodes('&', config.getString("commandBlockedMessage", "&cVous ne pouvez pas exécuter de commandes en étant mort."));
        String texteSon = config.getString("deathSound", "BLOCK_NOTE_BLOCK_BASS 0.35 0.6");
        deathSound = Son.lire(texteSon);
        if (deathSound == null && !Son.muet(texteSon)) {
            getLogger().warning("deathSound invalide : " + texteSon + ", BLOCK_NOTE_BLOCK_BASS utilisé.");
            deathSound = Son.lire("BLOCK_NOTE_BLOCK_BASS 0.35 0.6");
        }
        hideSpectatorMenu = config.getBoolean("hideSpectatorMenu", true);
        worldWhitelist = new HashSet<>(config.getStringList("worldWhitelist"));
    }

    private void createSpectatingFile() {
        spectatingFile = new File(getDataFolder(), "spectating.yml");
        if (!spectatingFile.exists()) {
            spectatingFile.getParentFile().mkdirs();
            try {
                spectatingFile.createNewFile();
            } catch (IOException e) {
                getLogger().log(Level.WARNING, "Impossible de créer spectating.yml", e);
            }
        }
        spectatingConfig = YamlConfiguration.loadConfiguration(spectatingFile);
    }

    private void saveSpectatingConfig() {
        // Sérialisé ici, sur le thread principal : la configuration est modifiée par les événements,
        // la parcourir depuis le thread asynchrone provoquait des accès concurrents
        final String data = spectatingConfig.saveToString();
        final long version = ++saveVersion;
        Bukkit.getScheduler().runTaskAsynchronously(this, () -> writeSpectating(data, version));
    }

    private void writeSpectating(String data, long version) {
        synchronized (saveLock) {
            if (version < savedVersion) return;
            savedVersion = version;
            try {
                Files.writeString(spectatingFile.toPath(), data, StandardCharsets.UTF_8);
            } catch (IOException e) {
                getLogger().log(Level.WARNING, "Impossible d'écrire spectating.yml", e);
            }
        }
    }

    // HIGHEST : les dégâts sont jugés mortels une fois que les autres plugins ont fini de les modifier
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onEntityDamage(EntityDamageEvent event) {
        if (!(event.getEntity() instanceof Player player)) return;
        if (!worldWhitelist.contains(player.getWorld().getName())) return;

        if (player.getHealth() - event.getFinalDamage() <= 0) {
            event.setCancelled(true);
            final DamageSource source = event.getDamageSource();
            if (onServerThread()) {
                resolveLethalDamage(player, source);
                return;
            }
            // Dégâts reçus pendant le tick d'un monde : la mort (gamemode, caméra, inventaire, événement de mort) passe par le thread principal
            UUID playerId = player.getUniqueId();
            if (!pendingDeaths.add(playerId)) return;
            Bukkit.getScheduler().runTask(this, () -> {
                pendingDeaths.remove(playerId);
                if (player.isOnline()) {
                    resolveLethalDamage(player, source);
                }
            });
        }
    }

    /** Coup mortel annulé en amont : la protection de mort (totem) passe avant la mort, comme en vanilla. Fil principal. */
    private void resolveLethalDamage(Player player, DamageSource source) {
        if (tryDeathProtection(player, source)) return;
        boolean cameraReady;
        try {
            cameraReady = handlePlayerDeath(player, source);
        } catch (RuntimeException e) {
            getLogger().log(Level.SEVERE, "Mort de " + player.getName() + " interrompue en cours de route, réapparition immédiate.", e);
            cameraReady = false;
        }
        if (!cameraReady) {
            // Sans caméra, le joueur resterait en spectateur libre et sans minuterie de réapparition
            BukkitRunnable pending = respawnTasks.remove(player.getUniqueId());
            if (pending != null) pending.cancel();
            respawnPlayer(player);
            return;
        }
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
            held.setAmount(held.getAmount() - 1);
            inventory.setItem(slot, held.getAmount() > 0 ? held : null);
            player.incrementStatistic(Statistic.USE_ITEM, held.getType());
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
            for (PotionEffectType type : remove.removeEffects().resolve(Registry.EFFECT)) {
                player.removePotionEffect(type);
            }
        } else if (effect instanceof ConsumeEffect.PlaySound sound) {
            player.getWorld().playSound(player.getLocation(), sound.sound().asString(), SoundCategory.PLAYERS, 1.0f, 1.0f);
        }
    }

    /** Rend faux si la caméra n'a pas pu être posée : l'appelant fait alors réapparaître le joueur tout de suite. */
    private boolean handlePlayerDeath(Player player, DamageSource source) {
        // Comme à une vraie mort : l'objet tenu au curseur et la grille de fabrication reviennent à l'inventaire,
        // donc au relevé des drops ci-dessous, au lieu de survivre à la mort
        player.closeInventory(InventoryCloseEvent.Reason.DEATH);
        player.setGameMode(GameMode.SPECTATOR);
        sendMaskedGameMode(player); // écrase, côté client seulement, le GM3 que setGameMode vient de diffuser
        player.sendTitle(deathTitle, deathSubtitle, deathTitleFadeIn, deathTitleStay, deathTitleFadeOut);
        playerLocations.put(player.getUniqueId(), player.getLocation());
        Son son = deathSound;
        if (son != null) son.jouer(player);

        player.setStatistic(Statistic.DEATHS, player.getStatistic(Statistic.DEATHS) + 1);
        // Responsable du coup mortel (le tireur pour une flèche) : la caméra se tourne vers lui
        Entity attacker = source.getCausingEntity();
        if (attacker != null) {
            playerAttackers.put(player.getUniqueId(), attacker);
        } else {
            playerAttackers.remove(player.getUniqueId());
        }
        if (attacker instanceof Player attackerPlayer) {
            attackerPlayer.setStatistic(Statistic.PLAYER_KILLS, attackerPlayer.getStatistic(Statistic.PLAYER_KILLS) + 1);
            // Les plugins qui lisent getKiller() sur l'événement de mort (hologramme) y retrouvent le tueur
            player.setKiller(attackerPlayer);
        }

        // Comme en vanilla : sans keepInventory, la Malédiction de disparition détruit l'objet au lieu de le lâcher.
        // La mort réelle étant annulée, ce passage vanilla n'a pas lieu : il est refait ici, avant la liste des drops.
        if (!player.getWorld().getGameRuleValue(GameRules.KEEP_INVENTORY)) {
            destroyVanishingItems(player.getInventory());
        }

        List<ItemStack> playerInventoryItems = new ArrayList<>();
        // getContents() renvoie aussi l'armure et la main secondaire, ajoutées plus bas : on ne prend que le stockage
        for (ItemStack item : player.getInventory().getStorageContents()) {
            if (item != null && item.getType() != Material.AIR) {
                playerInventoryItems.add(item.clone());
            }
        }
        for (ItemStack armorItem : player.getInventory().getArmorContents()) {
            if (armorItem != null && armorItem.getType() != Material.AIR) {
                playerInventoryItems.add(armorItem.clone());
            }
        }
        ItemStack offHandItem = player.getInventory().getItemInOffHand();
        if (offHandItem != null && offHandItem.getType() != Material.AIR) {
            playerInventoryItems.add(offHandItem.clone());
        }

        int expToDropBasedOnConfig = PerteExperience.aLacher(player.calculateTotalExperiencePoints(), expLossPercentage);
        PlayerDeathEvent deathEvent = createDeathEvent(player, playerInventoryItems, source);
        if (!player.getWorld().getGameRuleValue(GameRules.KEEP_INVENTORY)) {
            deathEvent.setDroppedExp(expToDropBasedOnConfig);
        }

        Location playerDeathLocation = player.getLocation().clone();
        Bukkit.getPluginManager().callEvent(deathEvent);

        boolean cameraReady = immobilizePlayer(player); // Cette méthode s'occupe de l'ArmorStand et du spectating
        if (cameraReady) {
            player.sendMessage(deathMessage.replace("{time}", String.valueOf(spectatingDuration / 20)));
        }

        boolean effectiveKeepInventory = player.getWorld().getGameRuleValue(GameRules.KEEP_INVENTORY) || deathEvent.getKeepInventory();

        if (!effectiveKeepInventory) {
            if (!deathEvent.getDrops().isEmpty()) {
                for (ItemStack itemToDrop : deathEvent.getDrops()) {
                    if (itemToDrop != null && itemToDrop.getType() != Material.AIR) {
                        player.getWorld().dropItemNaturally(playerDeathLocation, itemToDrop);
                    }
                }
            }
            player.getInventory().clear();
            player.getInventory().setArmorContents(new ItemStack[4]);
            player.getInventory().setItemInOffHand(null);

            int finalExpToDrop = deathEvent.getDroppedExp();
            if (finalExpToDrop > 0) {
                setTotalExperience(player, Math.max(0, player.calculateTotalExperiencePoints() - finalExpToDrop));
                // Valeur posée avant l'apparition : les plugins qui regroupent les orbes lisent la bonne quantité
                player.getWorld().spawn(playerDeathLocation, ExperienceOrb.class, orb -> orb.setExperience(finalExpToDrop));
            }
        } else {
            deathEvent.getDrops().clear();
            deathEvent.setDroppedExp(0);
        }

        markDead(player.getUniqueId());
        return cameraReady;
    }

    private static boolean vanishesOnDeath(ItemStack item) {
        return item != null && item.getType() != Material.AIR && item.containsEnchantment(Enchantment.VANISHING_CURSE);
    }

    /** Retire de l'inventaire (stockage, armure, main secondaire) les objets sous Malédiction de disparition. */
    private static void destroyVanishingItems(PlayerInventory inventory) {
        ItemStack[] storage = inventory.getStorageContents();
        boolean storageChanged = false;
        for (int i = 0; i < storage.length; i++) {
            if (vanishesOnDeath(storage[i])) {
                storage[i] = null;
                storageChanged = true;
            }
        }
        if (storageChanged) inventory.setStorageContents(storage);

        ItemStack[] armor = inventory.getArmorContents();
        boolean armorChanged = false;
        for (int i = 0; i < armor.length; i++) {
            if (vanishesOnDeath(armor[i])) {
                armor[i] = null;
                armorChanged = true;
            }
        }
        if (armorChanged) inventory.setArmorContents(armor);

        if (vanishesOnDeath(inventory.getItemInOffHand())) {
            inventory.setItemInOffHand(null);
        }
    }

    // --- NOUVELLE LOGIQUE D'IMMOBILISATION ET DE SPECTATING ---
    /** Pose la caméra et y attache le joueur ; faux si un autre plugin a refusé l'apparition de l'ArmorStand. */
    private boolean immobilizePlayer(Player player) {
        // Une mort pendant le spectateur (/kill) ne doit pas laisser l'ancienne caméra dans le monde
        ArmorStand previous = playerStands.remove(player.getUniqueId());
        if (previous != null) {
            previous.eject();
            previous.remove();
        }
        // Crée une nouvelle variable Location qui est 1.5 bloc au-dessus des pieds du joueur.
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

        // Fait monter le joueur sur l'ArmorStand
        armorStand.addPassenger(player);

        // --- MODIFICATION CLÉ ---
        // Définit la vue du joueur pour qu'elle corresponde à celle de l'ArmorStand.
        // Cela résout le problème de l'entité transparente et simplifie la rotation.
        player.setSpectatorTarget(armorStand);
        // ----------------------

        playerStands.put(player.getUniqueId(), armorStand);
        return true;
    }

    // --- NOUVELLE LOGIQUE DE LIBÉRATION ---
    private void freePlayer(Player player) {
        ArmorStand armorStand = playerStands.remove(player.getUniqueId());
        if (armorStand != null) {
            // --- MODIFICATION CLÉ ---
            // Il est crucial de libérer la caméra du joueur AVANT de retirer le véhicule.
            if (player.getSpectatorTarget() != null && player.getSpectatorTarget().equals(armorStand)) {
                player.setSpectatorTarget(player); // Le joueur se specte lui-même pour libérer la caméra.
            }
            // ----------------------

            armorStand.eject(); // Éjecter d'abord pour plus de sécurité
            if (armorStand.isValid()) {
                armorStand.remove();
            }
        }
    }

    private void scheduleRespawnAndFollowTasks(Player player) {
        UUID playerId = player.getUniqueId();

        if (respawnTasks.containsKey(playerId)) respawnTasks.remove(playerId).cancel();
        if (cameraLockTasks.containsKey(playerId)) cameraLockTasks.remove(playerId).cancel();

        BukkitRunnable respawnTask = new BukkitRunnable() {
            @Override
            public void run() {
                if (player.isOnline()) {
                    respawnPlayer(player);
                }
                respawnTasks.remove(playerId);
            }
        };
        respawnTask.runTaskLater(this, spectatingDuration);
        respawnTasks.put(playerId, respawnTask);

        // Tourne pour toutes les morts (et plus seulement celles causées par une entité) :
        // c'est ce verrou qui remet le joueur sur son ArmorStand s'il réussit à s'en détacher.
        BukkitRunnable cameraLockTask = new BukkitRunnable() {
            private int ticks = 0;

            @Override
            public void run() {
                if (!player.isOnline() || !playerStands.containsKey(playerId) || !respawnTasks.containsKey(playerId)) {
                    this.cancel();
                    cameraLockTasks.remove(playerId);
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

    // --- LA LOGIQUE DE ROTATION EST MAINTENANT APPLIQUÉE À L'ARMORSTAND ---
    private void followAttacker(Player player) {
        UUID playerId = player.getUniqueId();
        ArmorStand armorStand = playerStands.get(playerId);
        Entity attacker = playerAttackers.get(playerId);

        // On vérifie que toutes les entités nécessaires existent et sont valides
        if (armorStand != null && armorStand.isValid() && attacker != null && attacker.isValid() && player.getWorld().equals(attacker.getWorld())) {

            // Le rattachement de la caméra est assuré en amont par enforceSpectatorLock.

            // On calcule la direction depuis l'ArmorStand (la "caméra") vers l'attaquant
            Location standLocation = armorStand.getLocation();
            Location attackerLocation = attacker.getLocation();
            org.bukkit.util.Vector direction = attackerLocation.toVector().subtract(standLocation.toVector());

            float targetYaw = getLookAtYaw(direction);
            float targetPitch = getLookAtPitch(direction);

            // On récupère la rotation précédente de la "caméra" (l'armor stand)
            float lastYaw = lastPlayerYaw.getOrDefault(playerId, standLocation.getYaw());
            float lastPitch = lastPlayerPitch.getOrDefault(playerId, standLocation.getPitch());

            // Votre logique d'interpolation reste inchangée, elle est excellente pour le lissage
            float newYaw = interpolateAngle(lastYaw, targetYaw, 0.1f); // Vous pouvez ajuster le facteur
            float newPitch = interpolateAngle(lastPitch, targetPitch, 0.1f);
            // Rotation arrivée (moins de 0,05°) : rien à renvoyer au client, on évite une téléportation par tick
            if (Math.abs(newYaw - lastYaw) < 0.05f && Math.abs(newPitch - lastPitch) < 0.05f) return;

            // On sauvegarde la nouvelle rotation
            lastPlayerYaw.put(playerId, newYaw);
            lastPlayerPitch.put(playerId, newPitch);

            // --- MODIFICATION CLÉ ---
            // On applique la rotation à l'ARMOR STAND, pas au joueur.
            // La méthode teleport est la plus fiable pour mettre à jour la rotation d'une entité instantanément.
            standLocation.setYaw(newYaw);
            standLocation.setPitch(newPitch);
            armorStand.teleport(standLocation);
            // ----------------------
        }
    }

    private void respawnPlayer(Player player) {
        BukkitRunnable cameraLockTask = cameraLockTasks.remove(player.getUniqueId());
        if (cameraLockTask != null) {
            try {
                cameraLockTask.cancel();
            } catch (IllegalStateException ignored) {
            }
        }

        freePlayer(player); // Libère le joueur de l'ArmorStand ET de la vue spectateur
        player.setGameMode(GameMode.SURVIVAL);
        player.setWalkSpeed(0.2f);

        if (this.spawnCommand != null && !this.spawnCommand.isEmpty()) {
            String commandToExecute = this.spawnCommand.replace("%player%", player.getName());
            if (commandToExecute.startsWith("/")) {
                commandToExecute = commandToExecute.substring(1);
            }
            Bukkit.dispatchCommand(Bukkit.getConsoleSender(), commandToExecute);
        } else {
            getLogger().warning("spawnCommand n'est pas configuré. Téléportation au spawn du monde par défaut.");
            World spawnWorld = player.getWorld();
            if (spawnWorld.getSpawnLocation() == null && !Bukkit.getWorlds().isEmpty()) {
                spawnWorld = Bukkit.getWorlds().get(0);
            }
            player.teleport(spawnWorld.getSpawnLocation());
        }

        player.setHealth(player.getAttribute(org.bukkit.attribute.Attribute.MAX_HEALTH).getValue());
        player.setFoodLevel(20);
        player.setSaturation(5.0F);

        for (PotionEffect effect : player.getActivePotionEffects()) {
            player.removePotionEffect(effect.getType());
        }
        player.setFireTicks(0);

        playerAttackers.remove(player.getUniqueId());
        playerLocations.remove(player.getUniqueId());
        lastPlayerYaw.remove(player.getUniqueId());
        lastPlayerPitch.remove(player.getUniqueId());

        clearDead(player.getUniqueId());
    }

    /** Niveau, progression et total d'exp d'un coup, sans événement d'exp (comme le calcul vanilla du serveur). */
    private static void setTotalExperience(Player player, int amount) {
        player.setExperienceLevelAndProgress(amount);
        player.setTotalExperience(amount);
    }

    // Événement de mort « de notification » : message vide, le constructeur à message Component remplace celui à String.
    // La source est celle du coup mortel : les autres plugins y lisent la cause et le responsable de la mort.
    private static PlayerDeathEvent createDeathEvent(Player player, List<ItemStack> drops, DamageSource source) {
        return new PlayerDeathEvent(player, source, drops, 0, Component.empty(), true);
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

    // Les events de gestion de joueur restent inchangés et fonctionnels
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
        if (playerLocations.containsKey(event.getPlayer().getUniqueId())) {
            event.setCancelled(true);
            event.getPlayer().sendMessage(commandBlockedMessage);
        }
    }

    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent event) {
        UUID playerId = event.getPlayer().getUniqueId();
        if (network != null) network.left(playerId);
        playerAttackers.remove(playerId);
        if (playerLocations.containsKey(playerId)) {
            if (respawnTasks.containsKey(playerId)) respawnTasks.remove(playerId).cancel();
            if (cameraLockTasks.containsKey(playerId)) cameraLockTasks.remove(playerId).cancel();

            playerLocations.remove(playerId);
            lastPlayerYaw.remove(playerId);
            lastPlayerPitch.remove(playerId);
            freePlayer(event.getPlayer());
        }
    }

    @EventHandler
    public void onPlayerJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        if (network != null) {
            // l'état de mort vient de la base, relue une fois l'autre serveur déchargé du joueur
            network.arrive(player);
            return;
        }
        if (spectatingConfig.getBoolean(player.getUniqueId().toString())) {
            respawnPlayer(player);
        }
    }

    // Ces events restent des sécurités utiles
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

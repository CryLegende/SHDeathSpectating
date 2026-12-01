package org.Cry_Legende.sHDeathSpectating;

import io.papermc.paper.registry.RegistryAccess;
import io.papermc.paper.registry.RegistryKey;
import org.bukkit.Keyed;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Registry;
import org.bukkit.Sound;
import org.bukkit.attribute.Attribute;
import org.bukkit.block.Biome;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.EntityType;
import org.bukkit.potion.PotionEffectType;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Logger;

/**
 * Retrouve un objet du jeu (bloc, son, particule, effet…) à partir du nom écrit dans une config.
 * <p>
 * Accepte l'identifiant du jeu ({@code minecraft:entity.player.levelup}, {@code diamond_block}) comme l'ancien
 * nom en capitales ({@code ENTITY_PLAYER_LEVELUP}, {@code DIAMOND_BLOCK}). Un nom inconnu (faute de frappe,
 * objet renommé par une mise à jour de Minecraft) ne fait jamais planter le plugin : la méthode rend
 * {@code null} et écrit dans la console quel fichier et quelle option corriger.
 */
public final class NomsJeu {

    private static final Map<Registry<?>, Map<String, Object>> PAR_NOM = new ConcurrentHashMap<>();

    private NomsJeu() {
    }

    public static Material materiau(String nom, Logger log, String ou) {
        if (nom == null || nom.isBlank()) {
            return null;
        }
        Material m = Material.matchMaterial(nom.strip());
        if (m == null) {
            inconnu(log, ou, "bloc ou objet", nom);
        }
        return m;
    }

    public static Sound son(String nom, Logger log, String ou) {
        return chercher(registre(RegistryKey.SOUND_EVENT), nom, log, ou, "son");
    }

    public static Particle particule(String nom, Logger log, String ou) {
        return chercher(registre(RegistryKey.PARTICLE_TYPE), nom, log, ou, "particule");
    }

    public static PotionEffectType effet(String nom, Logger log, String ou) {
        return chercher(registre(RegistryKey.MOB_EFFECT), nom, log, ou, "effet");
    }

    public static Enchantment enchantement(String nom, Logger log, String ou) {
        return chercher(registre(RegistryKey.ENCHANTMENT), nom, log, ou, "enchantement");
    }

    public static EntityType entite(String nom, Logger log, String ou) {
        return chercher(registre(RegistryKey.ENTITY_TYPE), nom, log, ou, "créature");
    }

    public static Biome biome(String nom, Logger log, String ou) {
        return chercher(registre(RegistryKey.BIOME), nom, log, ou, "biome");
    }

    public static Attribute attribut(String nom, Logger log, String ou) {
        return chercher(registre(RegistryKey.ATTRIBUTE), nom, log, ou, "attribut");
    }

    private static <T extends Keyed> Registry<T> registre(RegistryKey<T> cle) {
        return RegistryAccess.registryAccess().getRegistry(cle);
    }

    /**
     * Cherche {@code nom} dans {@code registre} : identifiant complet ou court, puis ancien nom en capitales.
     * {@code log} peut être {@code null} pour une recherche silencieuse.
     */
    public static <T extends Keyed> T chercher(Registry<T> registre, String nom, Logger log, String ou, String quoi) {
        if (nom == null || nom.isBlank()) {
            return null;
        }
        String brut = nom.strip();
        NamespacedKey cle = NamespacedKey.fromString(brut.toLowerCase(Locale.ROOT));
        T trouve = cle == null ? null : registre.get(cle);
        if (trouve == null) {
            trouve = parAncienNom(registre, brut);
        }
        if (trouve == null) {
            inconnu(log, ou, quoi, nom);
        }
        return trouve;
    }

    @SuppressWarnings("unchecked")
    private static <T extends Keyed> T parAncienNom(Registry<T> registre, String nom) {
        Map<String, Object> index = PAR_NOM.computeIfAbsent(registre, r -> {
            Map<String, Object> m = new HashMap<>();
            registre.keyStream().forEach(k -> {
                T v = registre.get(k);
                if (v != null) {
                    m.putIfAbsent(ancienNom(k.getKey()), v);
                }
            });
            return m;
        });
        String voulu = nom.contains(":") ? nom.substring(nom.indexOf(':') + 1) : nom;
        return (T) index.get(ancienNom(voulu));
    }

    private static String ancienNom(String cle) {
        return cle.toUpperCase(Locale.ROOT).replace('.', '_').replace('/', '_').replace(' ', '_');
    }

    private static void inconnu(Logger log, String ou, String quoi, String nom) {
        if (log != null) {
            log.warning((ou == null ? "" : ou + " : ") + quoi + " inconnu « " + nom
                    + " », option ignorée. Vérifiez le nom (identifiant du jeu, ex. minecraft:...).");
        }
    }
}

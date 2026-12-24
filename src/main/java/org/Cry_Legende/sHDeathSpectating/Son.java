package org.Cry_Legende.sHDeathSpectating;

import org.Cry_Legende.socle.NomsJeu;
import org.bukkit.Sound;
import org.bukkit.entity.Player;

/** Son lu en config : « NOM [volume] [hauteur] », ancien nom (ENTITY_PLAYER_LEVELUP) ou clé (minecraft:entity.player.levelup). Vide ou « none » = muet. */
record Son(Sound son, float volume, float hauteur) {

    /** Null si le son est muet ou inconnu du jeu. */
    static Son lire(String texte) {
        if (muet(texte)) {
            return null;
        }
        String[] parties = texte.trim().split("\\s+");
        Sound son = NomsJeu.son(parties[0], null, null);
        return son == null ? null : new Son(son, parties.length > 1 ? nombre(parties[1]) : 1f, parties.length > 2 ? nombre(parties[2]) : 1f);
    }

    /** Vide ou « none » : pas de son voulu. */
    static boolean muet(String texte) {
        return texte == null || texte.isBlank() || texte.trim().equalsIgnoreCase("none");
    }

    private static float nombre(String texte) {
        try {
            return Float.parseFloat(texte);
        } catch (NumberFormatException e) {
            return 1f;
        }
    }

    /** Son entendu par ce joueur seul. */
    void jouer(Player joueur) {
        joueur.playSound(joueur.getLocation(), son, volume, hauteur);
    }
}

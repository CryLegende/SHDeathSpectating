package org.Cry_Legende.sHDeathSpectating;

/** Exp lâchée à la mort : un pourcentage de l'exp totale du joueur, jamais plus que ce qu'il a ni moins que rien. */
final class PerteExperience {

    private PerteExperience() {
    }

    /** Points d'exp à lâcher pour {@code pourcent} % de {@code total} (pourcentage ramené entre 0 et 100). */
    static int aLacher(int total, int pourcent) {
        if (total <= 0) {
            return 0;
        }
        int borne = Math.max(0, Math.min(100, pourcent));
        return (int) (total * (borne / 100.0));
    }
}

package org.Cry_Legende.sHDeathSpectating;

import java.util.List;

/** Ce que l'inventaire d'un joueur devient à sa mort. Sans lien avec le serveur, pour être essayé seul. */
final class ObjetsDeMort {

    private ObjetsDeMort() {
    }

    /**
     * Vide les cases d'un inventaire, comme le jeu : un objet de {@code gardes} ({@code PlayerDeathEvent#getItemsToKeep}) reste
     * à sa place et sort de la liste, une fois par exemplaire. Ce qui reste dans la liste n'était pas porté : à l'appelant de
     * le donner.
     */
    static <T> void vider(T[] cases, List<T> gardes) {
        for (int i = 0; i < cases.length; i++) {
            if (cases[i] != null && !gardes.remove((Object) cases[i])) {
                cases[i] = null;
            }
        }
    }
}

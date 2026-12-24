package org.Cry_Legende.sHDeathSpectating;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

/** Les objets d'un joueur qui meurt : ici des mots à la place des piles. */
class ObjetsDeMortTest {

    @Test
    void toutPartQuandRienNEstAGarder() {
        String[] cases = {"épée", null, "pomme"};
        ObjetsDeMort.vider(cases, new ArrayList<>());
        assertArrayEquals(new String[]{null, null, null}, cases);
    }

    @Test
    void unObjetGardeResteASaPlaceEtSortDeLaListe() {
        String[] cases = {"épée", "pomme", null, "casque"};
        List<String> gardes = new ArrayList<>(List.of("pomme", "casque"));
        ObjetsDeMort.vider(cases, gardes);
        assertArrayEquals(new String[]{null, "pomme", null, "casque"}, cases);
        assertEquals(List.of(), gardes, "un objet resté à sa place ne doit pas être donné une seconde fois");
    }

    @Test
    void unSeulExemplaireGardeParDemande() {
        String[] cases = {"pomme", "pomme"};
        ObjetsDeMort.vider(cases, new ArrayList<>(List.of("pomme")));
        assertArrayEquals(new String[]{"pomme", null}, cases);
    }

    @Test
    void unObjetQuIlNePortaitPasResteAAjouter() {
        String[] cases = {"épée"};
        List<String> gardes = new ArrayList<>(List.of("mot d'adieu"));
        ObjetsDeMort.vider(cases, gardes);
        assertArrayEquals(new String[]{null}, cases);
        assertEquals(List.of("mot d'adieu"), gardes);
    }
}

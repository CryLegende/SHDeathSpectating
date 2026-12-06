package org.Cry_Legende.sHDeathSpectating;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class PerteExperienceTest {

    @Test
    void dixPourCentDeLExpTotale() {
        assertEquals(39, PerteExperience.aLacher(394, 10)); // niveau 17 : 352 points au niveau 16 plus 42
        assertEquals(139, PerteExperience.aLacher(1395, 10)); // niveau 30
        assertEquals(0, PerteExperience.aLacher(5, 10));
    }

    @Test
    void jamaisPlusQueLExpDuJoueur() {
        assertEquals(40, PerteExperience.aLacher(40, 100));
        assertEquals(40, PerteExperience.aLacher(40, 250));
    }

    @Test
    void jamaisNegatifNiSansExp() {
        assertEquals(0, PerteExperience.aLacher(0, 10));
        assertEquals(0, PerteExperience.aLacher(-3, 10));
        assertEquals(0, PerteExperience.aLacher(100, -20));
        assertEquals(0, PerteExperience.aLacher(100, 0));
    }
}

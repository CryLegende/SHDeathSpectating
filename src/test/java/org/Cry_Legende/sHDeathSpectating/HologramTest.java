package org.Cry_Legende.sHDeathSpectating;

import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class HologramTest {

    private static String rendu(String ligne) {
        return PlainTextComponentSerializer.plainText().serialize(MiniMessage.miniMessage().deserialize(Hologram.legacyToMini(ligne)));
    }

    @Test
    void codesAvecEtCommercial() {
        assertEquals("« Cry est mort »", rendu("&8&l« &cCry &fest mort &8&l»"));
    }

    @Test
    void codesAvecParagraphe() {
        assertEquals("Cry est mort", rendu("§cCry §fest mort"));
    }

    @Test
    void couleurHexadecimale() {
        assertEquals("rouge", rendu("&#ff0000rouge"));
    }

    @Test
    void minimessageInchange() {
        assertEquals("« Cry est mort »", rendu("<dark_gray><bold>« </bold><red>Cry</red> <white>est mort</white> <dark_gray><bold>»</bold>"));
    }

    @Test
    void etCommercialSansCodeResteTel() {
        assertEquals("a & b", rendu("a & b"));
    }
}

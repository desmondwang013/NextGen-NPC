package llmnpc.brain;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * A character card (Phase 4, 2026-11-08): who the companion is, beyond the profile's way of
 * talking. The mod ships its own cards (media/llmnpc/cards); players can edit them or bring a
 * Tavern-style card (chara_card_v2, or the flat v1 layout) as JSON. Read once when the brain starts.
 *
 * Our layout: {"name": "Amy", "look": "...", "background": "...", "personality": ["loyal", ...],
 * "speech": "how she talks"}. Anything left out is simply not said.
 */
public final class Card {
    // Room for a full card: at 600 her own background and speech were cut in half, so the model had her dad and little
    // else of her (found 2026-12-16; they had grown to 1300 each on 12-08 and 12-09).
    public static final int MAX_FIELD_CHARS = 3000;

    public final String name;
    public final String look;
    public final String background;
    public final List<String> personality;
    public final String speech;
    public final List<String> life = new ArrayList<>();   // facts of her life every player's game shares (Life)
    // The towns she knows well enough to say where every place in them is (Places); anywhere else she does not know.
    public final List<String> knowsTowns = new ArrayList<>();

    Card(String name, String look, String background, List<String> personality, String speech) {
        this.name = name;
        this.look = look;
        this.background = background;
        this.personality = personality;
        this.speech = speech;
    }

    static String text(Object o) {
        if (!(o instanceof String s)) return "";
        return Py.cut(Py.strip(s.replace("{{user}}", "the player")), MAX_FIELD_CHARS);
    }

    /** Reads a card file; null when it is missing or unreadable (the brain then runs without one). */
    @SuppressWarnings("unchecked")
    public static Card load(File file) {
        if (file == null || !file.isFile()) return null;
        try {
            Object raw = Py.loads(Files.readString(file.toPath(), StandardCharsets.UTF_8));
            if (!(raw instanceof Map<?, ?>)) return null;
            Map<String, Object> m = (Map<String, Object>) raw;
            if (m.get("data") instanceof Map<?, ?> data && String.valueOf(m.get("spec")).startsWith("chara_card")) {
                m = (Map<String, Object>) data;   // Tavern v2/v3: the card is under "data"
            }
            String name = text(m.get("name"));
            if (name.isEmpty()) return null;
            List<String> personality = new ArrayList<>();
            Object p = m.get("personality");
            if (p instanceof List<?> l) {
                for (Object t : l) if (!text(t).isEmpty()) personality.add(text(t));
            } else if (!text(p).isEmpty()) {
                personality.add(text(p));
            }
            String look = text(m.get("look"));
            String background = text(m.get("background"));
            if (background.isEmpty()) {
                // Tavern: the description is who the character is; the scenario, where they are now.
                String description = text(m.get("description"));
                String scenario = text(m.get("scenario"));
                background = Py.strip(description + (scenario.isEmpty() ? "" : " " + scenario));
            }
            background = background.replace("{{char}}", name);
            look = look.replace("{{char}}", name);
            Card card = new Card(name, look, background, personality, text(m.get("speech")).replace("{{char}}", name));
            if (m.get("life") instanceof List<?> facts) for (Object f : facts) if (!text(f).isEmpty()) card.life.add(text(f));
            if (m.get("knows_towns") instanceof List<?> towns) for (Object t : towns) if (!text(t).isEmpty()) card.knowsTowns.add(text(t));
            Log.info("card", "character card " + file.getName() + ": " + name);
            return card;
        } catch (Exception exc) {
            Log.warn("card", "could not read the character card " + file + ": " + exc);
            return null;
        }
    }

    /** The profile's persona with this card's person in it; the profile's personality line gives way to the card's. */
    public Narrator.Profile apply(Narrator.Profile profile) {
        String persona = profile.persona;
        int at = persona.indexOf("\nPersonality: ");
        if (!personality.isEmpty() && at >= 0) persona = persona.substring(0, at);
        List<String> lines = new ArrayList<>();
        lines.add(persona);
        if (!background.isEmpty()) lines.add("Who you are: " + background);
        if (!look.isEmpty()) lines.add("How you look: " + look);
        if (!speech.isEmpty()) lines.add("How you talk: " + speech);
        if (!personality.isEmpty()) lines.add("Personality: " + String.join(", ", personality) + ". Let this shape your choices.");
        return new Narrator.Profile(profile.id, profile.label, String.join("\n", lines), profile.troubleLine, profile.traits);
    }
}

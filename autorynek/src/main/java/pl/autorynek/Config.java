package pl.autorynek;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

public class Config {
    public static class Rule {
        public String name;
        public double maxUnitPrice;
        public double sellUnitPrice; // 0 = nie sprzedawaj
        public boolean buy = true, sell = true;
        public String itemId;
        public String banned = "";           // zakazane teksty po przecinku
        public int limit;                    // ile sztuk kupic, 0 = bez limitu
        transient int done;
        public String lore = "";             // wymagany tekst w opisie
    }

    public String openCommand = "ah";
    public String sellCommand = "wystaw %price%";
    public String marketTitle = "aukcje";      // fragment tytulu okna rynku
    public String confirmTitle = "potwierd";   // fragment tytulu okna potwierdzenia
    public String cooldownText = "następny raz możesz";
    public String webhook = "";
    public int confirmSlot = -1;               // -1 = serwer nie wymaga potwierdzenia
    public int nextPageSlot = 53;
    public int pages = 3;                       // ile stron przejrzec przed odswiezeniem
    public int delayMs = 1000;
    public int reopenMs = 9000;               // co ile wyjsc z rynku i wejsc od nowa
    public String priceRegex = "(?i)cena[^0-9]*([0-9][0-9 .,]*)\\s*(mld|tys|k|m)?";
    public List<Rule> rules = new ArrayList<>();

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Path FILE = FabricLoader.getInstance().getConfigDir().resolve("autorynek.json");

    public static Config load() {
        try {
            if (Files.exists(FILE)) return GSON.fromJson(Files.readString(FILE), Config.class);
        } catch (Exception e) {
            // uszkodzony plik: nie nadpisuj go
            System.err.println("[AutoRynek] Blad configu: " + e.getMessage());
            return new Config();
        }
        Config c = new Config();
        c.save();
        return c;
    }

    public void save() {
        try {
            Files.writeString(FILE, GSON.toJson(this));
        } catch (IOException e) {
            System.err.println("[AutoRynek] Nie zapisano: " + e.getMessage());
        }
    }
}

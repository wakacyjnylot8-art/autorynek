package pl.autorynek;

import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.item.ItemStack;
import net.minecraft.registry.Registries;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

public class RynekScreen extends Screen {
    static final int BG = 0xF00E1013, PANEL = 0xFF171A1F, HOVER = 0xFF22272E,
            ACCENT = 0xFF2DD4BF, WHITE = 0xFFFFFFFF, GRAY = 0xFF8A929E;
    private static final String[] TABS = {"Przedmioty", "Ustawienia", "Historia", "Filtry"};

    private record Hit(int x, int y, int w, int h, Runnable action) {}
    private record Label(String text, int x, int y) {}

    private final AutoRynek mod;
    private final List<Hit> hits = new ArrayList<>();
    private final List<Label> labels = new ArrayList<>();
    private int tab, scroll, x, y;
    private Config.Rule selected;

    RynekScreen(AutoRynek mod) {
        super(Text.literal("AutoRynek"));
        this.mod = mod;
    }

    @Override
    protected void init() {
        x = (width - 400) / 2;
        y = (height - 230) / 2;
        labels.clear();
        if (tab == 0 && selected != null) {
            field("Nazwa", selected.name, 240, 45, s -> selected.name = s);
            field("Limit kupna (za szt.)", num(selected.maxUnitPrice), 240, 80, s -> selected.maxUnitPrice = price(s));
            field("Cena sprzedazy (za szt.)", num(selected.sellUnitPrice), 240, 115, s -> selected.sellUnitPrice = price(s));
        }
        if (tab == 3 && selected != null) {
            field("Wymagany tekst w opisie", selected.lore, 100, 60, s -> selected.lore = s);
            field("Zakazane (po przecinku)", selected.banned, 100, 100, s -> selected.banned = s);
            field("Limit sztuk (0 = bez)", Integer.toString(selected.limit), 100, 140,
                    s -> selected.limit = (int) price(s));
        }
        if (tab == 1) {
            Config c = mod.config;
            field("Komenda rynku", c.openCommand, 100, 45, s -> c.openCommand = s);
            field("Komenda sprzedazy", c.sellCommand, 100, 80, s -> c.sellCommand = s);
            field("Tytul okna rynku", c.marketTitle, 100, 115, s -> c.marketTitle = s);
            field("Opoznienie (ms, min. 500)", Integer.toString(c.delayMs), 100, 150,
                    s -> c.delayMs = (int) price(s));
            field("Webhook Discord", c.webhook, 100, 185, s -> c.webhook = s);
        }
    }

    private static String num(double d) {
        return d == Math.rint(d) ? Long.toString((long) d) : Double.toString(d);
    }

    private static double price(String s) {
        String t = s.trim().toLowerCase();
        String suffix = t.endsWith("mld") ? "mld" : t.endsWith("k") ? "k" : t.endsWith("m") ? "m" : null;
        if (suffix != null) t = t.substring(0, t.length() - suffix.length());
        return Math.max(0, AutoRynek.parse(t, suffix));
    }

    private void field(String label, String value, int dx, int dy, Consumer<String> save) {
        labels.add(new Label(label, x + dx, y + dy));
        TextFieldWidget f = new TextFieldWidget(textRenderer, x + dx + 5, y + dy + 16, 140, 12, Text.literal(label));
        f.setMaxLength(200);
        f.setDrawsBackground(false);
        f.setText(value);
        f.setChangedListener(save::accept);
        addDrawableChild(f);
    }

    private void button(DrawContext g, String text, int bx, int by, int w, boolean active,
                        int mx, int my, Runnable action) {
        boolean over = mx >= bx && mx < bx + w && my >= by && my < by + 18;
        g.fill(bx, by, bx + w, by + 18, active ? ACCENT : over ? HOVER : PANEL);
        g.drawText(textRenderer, text, bx + 6, by + 5, active ? BG : WHITE, false);
        hits.add(new Hit(bx, by, w, 18, action));
    }

    private void open(int newTab) {
        tab = newTab;
        clearAndInit();
    }

    @Override
    public void renderBackground(DrawContext g, int mx, int my, float delta) {
        g.fill(0, 0, width, height, 0x80000000);
        g.fill(x, y, x + 400, y + 230, BG);
        g.fill(x, y + 28, x + 400, y + 29, HOVER);
        g.fill(x + 92, y + 29, x + 93, y + 230, HOVER);
        for (Label l : labels) g.fill(l.x, l.y + 11, l.x + 150, l.y + 29, PANEL);
    }

    @Override
    public void render(DrawContext g, int mx, int my, float delta) {
        super.render(g, mx, my, delta);
        hits.clear();
        g.drawText(textRenderer, "AUTORYNEK", x + 10, y + 10, ACCENT, false);
        boolean on = mod.mode != AutoRynek.Mode.OFF;
        button(g, on ? "Stop" : "Start", x + 345, y + 5, 45, !on, mx, my, () -> {
            mod.setMode(on ? AutoRynek.Mode.OFF : AutoRynek.Mode.BUY);
            if (!on) close();
        });
        for (int i = 0; i < TABS.length; i++) {
            int t = i;
            button(g, TABS[i], x + 6, y + 36 + i * 22, 80, tab == i, mx, my, () -> open(t));
        }
        for (Label l : labels) g.drawText(textRenderer, l.text, l.x, l.y, GRAY, false);

        if (tab == 2) {
            button(g, "Reset statystyk", x + 98, y + 204, 92, false, mx, my, mod::resetStats);
            button(g, "Kopiuj kod", x + 194, y + 204, 70, false, mx, my, mod::exportRules);
            button(g, "Wklej kod", x + 268, y + 204, 66, false, mx, my, () -> {
                mod.importRules();
                selected = null;
            });
        }
        if (tab == 0) items(g, mx, my);
        if (tab == 3) {
            g.drawText(textRenderer, selected == null ? "Najpierw wybierz przedmiot w Przedmiotach" : selected.name,
                    x + 100, y + 40, ACCENT, false);
        }
        if (tab == 2) {
            if (mod.history.isEmpty()) g.drawText(textRenderer, "Brak wpisow", x + 100, y + 40, GRAY, false);
            for (int i = 0; i < Math.min(12, mod.history.size()); i++) {
                g.drawText(textRenderer, mod.history.get(i), x + 100, y + 38 + i * 13, WHITE, false);
            }
        }
    }

    private void items(DrawContext g, int mx, int my) {
        button(g, "+ Dodaj z reki", x + 98, y + 35, 132, false, mx, my, () -> {
            Config.Rule r = mod.addHeld(0, 0);
            if (r != null) { selected = r; clearAndInit(); }
        });
        List<Config.Rule> rules = mod.config.rules;
        scroll = Math.max(0, Math.min(scroll, rules.size() - 7));
        for (int i = scroll; i < Math.min(rules.size(), scroll + 7); i++) {
            Config.Rule r = rules.get(i);
            int ry = y + 58 + (i - scroll) * 24;
            g.fill(x + 98, ry, x + 230, ry + 22, r == selected ? HOVER : PANEL);
            if (r == selected) g.fill(x + 98, ry, x + 100, ry + 22, ACCENT);
            if (r.itemId != null) {
                g.drawItem(new ItemStack(Registries.ITEM.get(Identifier.of(r.itemId))), x + 103, ry + 3);
            }
            g.drawText(textRenderer, textRenderer.trimToWidth(r.name, 105), x + 123, ry + 3, WHITE, false);
            g.drawText(textRenderer, "do " + num(r.maxUnitPrice), x + 123, ry + 13, GRAY, false);
            hits.add(new Hit(x + 98, ry, 132, 22, () -> { selected = r; clearAndInit(); }));
        }
        if (selected == null) return;
        Config.Rule r = selected;
        button(g, "Kupno: " + (r.buy ? "TAK" : "NIE"), x + 240, y + 150, 73, r.buy, mx, my, () -> r.buy = !r.buy);
        button(g, "Sprz.: " + (r.sell ? "TAK" : "NIE"), x + 317, y + 150, 73, r.sell, mx, my, () -> r.sell = !r.sell);
        button(g, "Usun", x + 345, y + 204, 45, false, mx, my, () -> {
            rules.remove(r);
            selected = null;
            clearAndInit();
        });
    }

    @Override
    public boolean mouseClicked(double mx, double my, int btn) {
        if (btn == 0) {
            for (Hit h : List.copyOf(hits)) {
                if (mx >= h.x && mx < h.x + h.w && my >= h.y && my < h.y + h.h) {
                    h.action.run();
                    return true;
                }
            }
        }
        return super.mouseClicked(mx, my, btn);
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double horizontal, double vertical) {
        scroll -= (int) Math.signum(vertical);
        return true;
    }

    @Override
    public void removed() {
        mod.config.save();
    }

    @Override
    public boolean shouldPause() {
        return false;
    }
}

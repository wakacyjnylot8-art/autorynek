package pl.autorynek;

import com.mojang.brigadier.arguments.DoubleArgumentType;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.ingame.GenericContainerScreen;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.tooltip.TooltipType;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.text.Text;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static net.fabricmc.fabric.api.client.command.v2.ClientCommandManager.argument;
import static net.fabricmc.fabric.api.client.command.v2.ClientCommandManager.literal;

public class AutoRynek implements ClientModInitializer {
    enum Mode { OFF, BUY, SELL }

    Config config;
    Mode mode = Mode.OFF;
    final java.util.List<String> history = new java.util.ArrayList<>();
    private int bought;
    private double spent;
    private long started;
    private long next;
    private int sellSlot = -1;
    private int page = 1;
    private record Pending(Config.Rule rule, ItemStack stack, double price, long at) {}
    private Pending pending;
    private boolean confirming;
    private int confirmSyncId = -1;
    private long confirmAt;
    private long confirmLastClickAt;
    private long confirmMissingSince;
    private boolean reopen;
    private long lastRefresh;
    private long openedAt;
    private final java.util.Map<String, Long> recent = new java.util.HashMap<>();

    @Override
    public void onInitializeClient() {
        config = Config.load();
        var key = net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper.registerKeyBinding(
                new net.minecraft.client.option.KeyBinding("Otworz AutoRynek",
                        org.lwjgl.glfw.GLFW.GLFW_KEY_RIGHT_SHIFT, "AutoRynek"));
        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            while (key.wasPressed()) mc.setScreen(new RynekScreen(this));
            // END zatrzymuje bota takze w otwartym oknie rynku
            if (mode != Mode.OFF && net.minecraft.client.util.InputUtil.isKeyPressed(
                    mc.getWindow().getHandle(), org.lwjgl.glfw.GLFW.GLFW_KEY_END)) setMode(Mode.OFF);
        });
        net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback.EVENT.register((g, t) -> hud(g));
        ClientTickEvents.END_CLIENT_TICK.register(this::autoConfirm);
        ClientTickEvents.END_CLIENT_TICK.register(this::tick);
        net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents.GAME.register((msg, overlay) -> {
            String t = config.cooldownText.toLowerCase(Locale.ROOT);
            String text = msg.getString().toLowerCase(Locale.ROOT);
            if (text.contains("zbyt szybko od") || (!t.isEmpty() && text.contains(t))) {
                next = System.currentTimeMillis() + 5000; // serwer kaze czekac
            }
        });
        ClientPlayConnectionEvents.DISCONNECT.register((h, c) -> mode = Mode.OFF);

        ClientCommandRegistrationCallback.EVENT.register((d, access) -> d.register(literal("ar")
            .then(literal("start").executes(c -> setMode(Mode.BUY)))
            .then(literal("sprzedaj").executes(c -> setMode(Mode.SELL)))
            .then(literal("stop").executes(c -> setMode(Mode.OFF)))
            .then(literal("reload").executes(c -> { config = Config.load(); say("Wczytano config"); return 1; }))
            .then(literal("lista").executes(c -> {
                config.rules.forEach(r -> say(r.name + " | kup <= " + r.maxUnitPrice + " | sprzedaj " + r.sellUnitPrice));
                return 1;
            }))
            .then(literal("dodaj")
                .then(argument("kupDo", DoubleArgumentType.doubleArg(0))
                    .then(argument("sprzedajZa", DoubleArgumentType.doubleArg(0))
                        .executes(c -> add(DoubleArgumentType.getDouble(c, "kupDo"),
                                           DoubleArgumentType.getDouble(c, "sprzedajZa"))))))
            .then(literal("usun").executes(c -> {
                String n = heldName();
                config.rules.removeIf(r -> r.name.equalsIgnoreCase(n));
                config.save();
                say("Usunieto: " + n);
                return 1;
            }))));
    }

    int setMode(Mode m) {
        if (mode == Mode.OFF) started = System.currentTimeMillis();
        mode = m;
        next = System.currentTimeMillis() + 500;
        sellSlot = -1;
        page = 1;
        pending = null;
        confirming = false;
        confirmSyncId = -1;
        confirmAt = 0;
        confirmLastClickAt = 0;
        confirmMissingSince = 0;
        reopen = false;
        if (m == Mode.BUY) config.rules.forEach(r -> r.done = 0);
        say("Tryb: " + m + " (wersja 1.0.3)");
        return 1;
    }

    private String heldName() {
        return MinecraftClient.getInstance().player.getMainHandStack().getName().getString();
    }

    private int add(double buy, double sell) {
        return addHeld(buy, sell) == null ? 0 : 1;
    }

    Config.Rule addHeld(double buy, double sell) {
        ItemStack held = MinecraftClient.getInstance().player.getMainHandStack();
        if (held.isEmpty()) {
            say("Wez przedmiot do reki");
            return null;
        }
        Config.Rule r = new Config.Rule();
        r.name = heldName();
        r.itemId = net.minecraft.registry.Registries.ITEM.getId(held.getItem()).toString();
        r.maxUnitPrice = buy;
        r.sellUnitPrice = sell;
        config.rules.removeIf(x -> x.name.equalsIgnoreCase(r.name));
        config.rules.add(r);
        config.save();
        say("Dodano: " + r.name);
        return r;
    }

    private void hud(net.minecraft.client.gui.DrawContext g) {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mode == Mode.OFF || mc.options.hudHidden) return;
        long s = (System.currentTimeMillis() - started) / 1000;
        String[] lines = {
            "AUTORYNEK  " + (mode == Mode.BUY ? "kupuje" : "sprzedaje"),
            String.format("Czas: %02d:%02d:%02d", s / 3600, s / 60 % 60, s % 60),
            "Zakupy: " + bought,
            "Wydane (szac.): " + Math.round(spent),
            "Ostatni: " + (history.isEmpty() ? "-" : history.get(0).substring(history.get(0).indexOf("  ") + 2))
        };
        int w = 130;
        for (String l : lines) w = Math.max(w, mc.textRenderer.getWidth(l) + 14);
        g.fill(6, 6, 6 + w, 74, 0xC00E1013);
        g.fill(6, 6, 8, 74, RynekScreen.ACCENT);
        for (int i = 0; i < lines.length; i++) {
            g.drawTextWithShadow(mc.textRenderer, lines[i], 13, 11 + i * 12,
                    i == 0 ? RynekScreen.ACCENT : RynekScreen.WHITE);
        }
    }

    private void tick(MinecraftClient mc) {
        if (mode == Mode.OFF || mc.player == null || System.currentTimeMillis() < next) return;
        // skanowanie nie wysyla pakietow, wiec moze byc czeste
        next = System.currentTimeMillis() + (mode == Mode.BUY ? 150 : Math.max(500, config.delayMs));
        if (mode == Mode.BUY) buy(mc); else sell(mc);
    }

    private void buy(MinecraftClient mc) {
        long now = System.currentTimeMillis();
        boolean canRefresh = now - lastRefresh >= Math.max(500, config.delayMs);
        if (mc.currentScreen == null) {
            reopen = false;
            if (canRefresh) {
                lastRefresh = now;
                openedAt = now;
                mc.player.networkHandler.sendChatCommand(config.openCommand);
            }
            return;
        }
        if (!(mc.currentScreen instanceof GenericContainerScreen screen)) return;
        String title = screen.getTitle().getString().toLowerCase(Locale.ROOT);
        var handler = screen.getScreenHandler();
        int size = handler.getRows() * 9;

        if (reopen) { // po zakupie zamknij i wejdz na rynek od nowa
            reopen = false;
            mc.player.closeHandledScreen();
            return;
        }

        if (pending != null && confirming) return; // czekaj na odpowiedz serwera po kliknieciu
        if (findConfirmPaper(handler, size, false) >= 0) return; // okno potwierdzenia obsluguje autoConfirm
        if (pending != null) {
            if (now - pending.at() < 6000) return; // czekaj na okno potwierdzenia
            pending = null;
        }

        boolean market = title.contains(config.marketTitle.toLowerCase(Locale.ROOT))
                || (size == 54 && (named(handler.getSlot(53).getStack(), "następna strona")
                || named(handler.getSlot(8).getStack(), "twoje przedmioty")
                || named(handler.getSlot(17).getStack(), "sortowanie")));
        if (!market) return;

        if (now - openedAt >= Math.max(3000, config.reopenMs)) {
            mc.player.closeHandledScreen(); // w nastepnym kroku otworzy rynek od nowa
            return;
        }

        int back = button(handler, size - 9, size, "poprzednia");
        if (back < 0) {
            for (int i = 0; i < Math.min(36, size); i++) {
                if (i % 9 >= 7) continue;
                ItemStack stack = handler.getSlot(i).getStack();
                Config.Rule rule = find(stack);
                if (rule == null || !rule.buy || !hasLore(mc, stack, rule.lore)) continue;
                if (isBanned(mc, stack, rule.banned)) continue;
                if (rule.limit > 0 && rule.done + stack.getCount() > rule.limit) continue;
                double price = price(mc, stack);
                if (price <= 0 || price / stack.getCount() > rule.maxUnitPrice) continue;
                String offer = rule.name + "|" + stack.getCount() + "|" + price;
                if (now - recent.getOrDefault(offer, 0L) < 5000) continue;
                recent.put(offer, now);
                pending = new Pending(rule, stack.copy(), price, now);
                say("Klikam " + rule.name + " za " + Math.round(price));
                click(mc, handler.syncId, i);
                return;
            }
        }
        if (!canRefresh) return;
        lastRefresh = now;
        int target = back >= 0 ? back : button(handler, size - 9, size, "następna");
        if (target >= 0) click(mc, handler.syncId, target);
        else mc.player.closeHandledScreen();
    }

    // Klikaj papier po prawej stronie okna potwierdzenia ponownie,
    // dopoki serwer nie zamknie/nie zmieni GUI.
    private void autoConfirm(MinecraftClient mc) {
        if (mode != Mode.BUY || pending == null || mc.player == null) return;

        long now = System.currentTimeMillis();
        boolean confirmationScreen = isConfirmationScreen(mc);
        var handler = mc.player.currentScreenHandler;
        int containerSlots = Math.max(0, handler.slots.size() - 36);
        int paperSlot = confirmationScreen ? findConfirmPaper(handler, containerSlots, true)
                : findConfirmPaper(handler, containerSlots, false);

        if (confirming) {
            // Sukces rozpoznajemy dopiero wtedy, gdy samo okno potwierdzenia zniknie
            // lub zostanie zastapione innym GUI. Sam brak papieru nie wystarcza.
            boolean sameConfirmation = confirmationScreen && handler.syncId == confirmSyncId;
            if (!sameConfirmation) {
                if (confirmMissingSince == 0) confirmMissingSince = now;
                if (now - confirmMissingSince >= 500) completePurchase(mc);
                return;
            }

            confirmMissingSince = 0;
            if (paperSlot >= 0 && now - confirmLastClickAt >= 350) {
                // Serwer nadal pokazuje okno — ponawiamy klikniecie papieru.
                click(mc, handler.syncId, paperSlot);
                confirmLastClickAt = now;
            }

            if (now - confirmAt > 10000) {
                say("Okno potwierdzenia nadal jest otwarte po 10 s — zatrzymuję kupowanie");
                pending = null;
                confirming = false;
                confirmSyncId = -1;
                confirmAt = 0;
                confirmLastClickAt = 0;
                confirmMissingSince = 0;
                setMode(Mode.OFF);
            }
            return;
        }

        // Oczekujemy na okno potwierdzenia po kliknieciu znalezionego przedmiotu.
        if (!confirmationScreen || paperSlot < 0) return;

        Pending p = pending;
        double shown = price(mc, handler.getSlot(paperSlot).getStack());
        if (shown > p.price() * 1.001) {
            say("Cena wzrosla, nie potwierdzam");
            pending = null;
            return;
        }

        confirming = true;
        confirmSyncId = handler.syncId;
        confirmAt = now;
        confirmLastClickAt = now;
        confirmMissingSince = 0;
        click(mc, handler.syncId, paperSlot);
        say("Klikam papier potwierdzenia — ponawiam do zamknięcia GUI");
    }

    private boolean isConfirmationScreen(MinecraftClient mc) {
        if (!(mc.currentScreen instanceof GenericContainerScreen screen)) return false;
        String title = screen.getTitle().getString().toLowerCase(Locale.ROOT);
        String wanted = config.confirmTitle == null ? "potwierd" : config.confirmTitle.toLowerCase(Locale.ROOT);
        if (!wanted.isBlank() && title.contains(wanted)) return true;

        // Niektore serwery maja neutralny tytul GUI; wtedy rozpoznaj okno po papierze.
        var handler = screen.getScreenHandler();
        int containerSlots = handler.getRows() * 9;
        for (int i = 0; i < containerSlots; i++) {
            var slot = handler.getSlot(i);
            ItemStack stack = slot.getStack();
            if (slot.x >= 88 && stack.isOf(net.minecraft.item.Items.PAPER)
                    && (named(stack, "potwierd") || (!wanted.isBlank() && named(stack, wanted)))) return true;
        }
        return false;
    }

    private int findConfirmPaper(net.minecraft.screen.ScreenHandler handler, int containerSlots,
                                 boolean acceptAnyRightPaper) {
        String wanted = config.confirmTitle == null ? "potwierd" : config.confirmTitle.toLowerCase(Locale.ROOT);
        for (int i = 0; i < containerSlots; i++) {
            var slot = handler.getSlot(i);
            ItemStack stack = slot.getStack();
            if (!stack.isOf(net.minecraft.item.Items.PAPER)) continue;
            // Slot musi byc po prawej stronie okna kontenera.
            if (slot.x < 88) continue;
            if (acceptAnyRightPaper || named(stack, wanted) || named(stack, "potwierd")) return i;
        }
        return -1;
    }

    private void completePurchase(MinecraftClient mc) {
        Pending p = pending;
        if (p == null) return;
        double cost = p.price();
        int count = p.stack().getCount();
        bought++;
        spent += cost;
        p.rule().done += count;
        history.add(0, java.time.LocalTime.now().withNano(0) + "  " + p.rule().name + " x" + count + "  " + Math.round(cost));
        say("Serwer zamknął potwierdzenie — zakup przyjęty: " + p.rule().name + " za " + Math.round(cost));
        webhook("Zakup: " + p.rule().name + " x" + count + " za " + Math.round(cost));
        pending = null;
        confirming = false;
        confirmSyncId = -1;
        confirmAt = 0;
        confirmLastClickAt = 0;
        confirmMissingSince = 0;
        reopen = true;
        next = System.currentTimeMillis() + 600;
    }

    // szuka przycisku po nazwie w dolnym rzedzie okna rynku
    private static int button(net.minecraft.screen.GenericContainerScreenHandler handler, int from, int size, String text) {
        for (int i = from; i < size; i++) {
            if (named(handler.getSlot(i).getStack(), text)) return i;
        }
        return -1;
    }

    // jeden krok wybiera slot, nastepny wystawia (serwer musi dostac zmiane slotu)
    private void sell(MinecraftClient mc) {
        if (mc.currentScreen != null) return;
        var inv = mc.player.getInventory();
        if (sellSlot >= 0) {
            ItemStack stack = inv.getStack(sellSlot);
            Config.Rule rule = find(stack);
            if (rule != null && rule.sell && rule.sellUnitPrice > 0 && inv.selectedSlot == sellSlot) {
                long total = Math.round(rule.sellUnitPrice * stack.getCount());
                mc.player.networkHandler.sendChatCommand(config.sellCommand.replace("%price%", Long.toString(total)));
            }
        }
        for (int i = sellSlot + 1; i < 9; i++) {
            Config.Rule rule = find(inv.getStack(i));
            if (rule != null && rule.sell && rule.sellUnitPrice > 0) {
                sellSlot = i;
                inv.selectedSlot = i;
                return;
            }
        }
        setMode(Mode.OFF);
    }

    private boolean hasLore(MinecraftClient mc, ItemStack stack, String wanted) {
        if (wanted == null || wanted.isBlank()) return true;
        String w = wanted.toLowerCase(Locale.ROOT);
        return stack.getTooltip(Item.TooltipContext.create(mc.world), mc.player, TooltipType.BASIC).stream()
                .anyMatch(l -> l.getString().toLowerCase(Locale.ROOT).contains(w));
    }

    private boolean isBanned(MinecraftClient mc, ItemStack stack, String list) {
        if (list == null) return false;
        for (String word : list.split(",")) {
            if (!word.isBlank() && hasLore(mc, stack, word.trim())) return true;
        }
        return false;
    }

    void resetStats() {
        bought = 0;
        spent = 0;
        history.clear();
        recent.clear();
        config.rules.forEach(r -> r.done = 0);
    }

    // kod zawiera tylko liste przedmiotow (bez webhooka)
    void exportRules() {
        String json = new com.google.gson.Gson().toJson(config.rules);
        MinecraftClient.getInstance().keyboard.setClipboard(java.util.Base64.getEncoder()
                .encodeToString(json.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        say("Skopiowano kod");
    }

    void importRules() {
        try {
            String code = MinecraftClient.getInstance().keyboard.getClipboard().trim();
            String json = new String(java.util.Base64.getDecoder().decode(code), java.nio.charset.StandardCharsets.UTF_8);
            Config.Rule[] rules = new com.google.gson.Gson().fromJson(json, Config.Rule[].class);
            if (rules == null || java.util.Arrays.stream(rules).anyMatch(r -> r == null || r.name == null)) {
                throw new IllegalArgumentException();
            }
            config.rules = new java.util.ArrayList<>(java.util.List.of(rules));
            config.save();
            say("Wczytano przedmiotow: " + rules.length);
        } catch (RuntimeException e) {
            say("Zly kod w schowku");
        }
    }

    private void webhook(String text) {
        if (!config.webhook.startsWith("https://discord.com/api/webhooks/")) return;
        try {
            var request = java.net.http.HttpRequest.newBuilder(java.net.URI.create(config.webhook.trim()))
                    .header("Content-Type", "application/json")
                    .POST(java.net.http.HttpRequest.BodyPublishers.ofString(
                            new com.google.gson.Gson().toJson(java.util.Map.of("content", text))))
                    .build();
            java.net.http.HttpClient.newHttpClient().sendAsync(request, java.net.http.HttpResponse.BodyHandlers.discarding());
        } catch (IllegalArgumentException e) {
            say("Zly adres webhooka");
        }
    }

    private static boolean named(ItemStack stack, String text) {
        return !stack.isEmpty() && stack.getName().getString().toLowerCase(Locale.ROOT).contains(text);
    }

    private Config.Rule find(ItemStack stack) {
        if (stack.isEmpty()) return null;
        String n = stack.getName().getString();
        for (Config.Rule r : config.rules) if (r.name.equalsIgnoreCase(n)) return r;
        return null;
    }

    private double price(MinecraftClient mc, ItemStack stack) {
        Pattern p = Pattern.compile(config.priceRegex);
        for (Text line : stack.getTooltip(Item.TooltipContext.create(mc.world), mc.player, TooltipType.BASIC)) {
            Matcher m = p.matcher(line.getString());
            if (m.find()) return parse(m.group(1), m.group(2));
        }
        return -1;
    }

    static double parse(String num, String suffix) {
        String n = num.replace(" ", "");
        // separator + 1-2 cyfry na koncu = ulamek, reszta to tysiace
        if (n.matches(".*[.,][0-9]{1,2}")) {
            int i = Math.max(n.lastIndexOf('.'), n.lastIndexOf(','));
            n = n.substring(0, i).replaceAll("[.,]", "") + "." + n.substring(i + 1);
        } else {
            n = n.replaceAll("[.,]", "");
        }
        double mult = suffix == null ? 1 : switch (suffix.toLowerCase(Locale.ROOT)) {
            case "k", "tys" -> 1e3;
            case "m" -> 1e6;
            case "mld" -> 1e9;
            default -> 1;
        };
        try {
            return Double.parseDouble(n) * mult;
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private void click(MinecraftClient mc, int syncId, int slot) {
        mc.interactionManager.clickSlot(syncId, slot, 0, SlotActionType.PICKUP, mc.player);
    }

    private void say(String s) {
        var player = MinecraftClient.getInstance().player;
        if (player != null) player.sendMessage(Text.literal("[AutoRynek] " + s), false);
    }
}

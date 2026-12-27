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

    @Override
    public void onInitializeClient() {
        config = Config.load();
        var key = net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper.registerKeyBinding(
                new net.minecraft.client.option.KeyBinding("Otworz AutoRynek",
                        org.lwjgl.glfw.GLFW.GLFW_KEY_RIGHT_SHIFT, "AutoRynek"));
        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            while (key.wasPressed()) mc.setScreen(new RynekScreen(this));
        });
        net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback.EVENT.register((g, t) -> hud(g));
        ClientTickEvents.END_CLIENT_TICK.register(this::tick);
        ClientPlayConnectionEvents.DISCONNECT.register((h, c) -> mode = Mode.OFF);

        ClientCommandRegistrationCallback.EVENT.register((d, access) -> d.register(literal("rynek")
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
        say("Tryb: " + m);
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
            "Proby kupna: " + bought,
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
        next = System.currentTimeMillis() + Math.max(500, config.delayMs);
        if (mode == Mode.BUY) buy(mc); else sell(mc);
    }

    private void buy(MinecraftClient mc) {
        if (mc.currentScreen == null) {
            mc.player.networkHandler.sendChatCommand(config.openCommand);
            return;
        }
        if (!(mc.currentScreen instanceof GenericContainerScreen screen)) return;
        String title = screen.getTitle().getString().toLowerCase(Locale.ROOT);
        var handler = screen.getScreenHandler();
        int size = handler.getRows() * 9;

        if (config.confirmSlot >= 0 && title.contains(config.confirmTitle.toLowerCase(Locale.ROOT))) {
            if (config.confirmSlot < size) click(mc, handler.syncId, config.confirmSlot);
            return;
        }
        // nigdy nie klikaj w zwyklych skrzyniach
        if (!title.contains(config.marketTitle.toLowerCase(Locale.ROOT))) return;

        // ostatni rzad to przyciski
        for (int i = 0; i < size - 9; i++) {
            ItemStack stack = handler.getSlot(i).getStack();
            Config.Rule rule = find(stack);
            if (rule == null || !rule.buy) continue;
            double price = price(mc, stack);
            if (price > 0 && price / stack.getCount() <= rule.maxUnitPrice) {
                say("Kupuje " + rule.name + " x" + stack.getCount() + " za " + price);
                click(mc, handler.syncId, i);
                bought++;
                spent += price;
                history.add(0, java.time.LocalTime.now().withNano(0) + "  " + rule.name + " x" + stack.getCount() + "  " + Math.round(price));
                return;
            }
        }
        if (config.refreshSlot >= 0 && config.refreshSlot < size) click(mc, handler.syncId, config.refreshSlot);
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

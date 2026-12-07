package com.t3mimn.paymentalerts;

import com.mojang.brigadier.arguments.DoubleArgumentType;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.render.RenderTickCounter;
import net.minecraft.client.sound.PositionedSoundInstance;
import net.minecraft.sound.SoundEvent;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;

import java.awt.Color;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Random;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class PaymentAlertsMod implements ClientModInitializer {

    private static final Pattern[] PATTERNS = {
        Pattern.compile("(?i)^\\s*([.*\\w]{2,17}) (?:has )?(?:paid|sent) you \\$?([\\d,]+(?:\\.\\d+)?)\\s*([kmbt])?\\b"),
        Pattern.compile("(?i)^\\s*you (?:have )?received \\$?([\\d,]+(?:\\.\\d+)?)\\s*([kmbt])?\\s*from ([.*\\w]{2,17})")
    };

    private static final String[] LABELS = {
        "PAYMENT", "PAYMENT RECEIVED", "BIG MONEY", "HUGE PAYMENT", "MEGA PAYMENT", "INSANE PAYMENT"
    };
    private static final int MAX_PARTICLES = 2600;
    private static final Random RNG = new Random();

    private static final List<Alert> alerts = new ArrayList<>();
    private static final List<Particle> particles = new ArrayList<>();
    private static final List<Ring> rings = new ArrayList<>();
    private static final List<Burst> bursts = new ArrayList<>();
    private static final List<Flash> flashes = new ArrayList<>();

    private static long lastFrame = System.currentTimeMillis();
    private static boolean soundOn = true;
    private static String lastText = "";
    private static long lastTextTime = 0;

    @Override
    public void onInitializeClient() {
        ClientReceiveMessageEvents.GAME.register((msg, overlay) -> handle(msg.getString()));

        HudElementRegistry.addLast(Identifier.of("paymentalerts", "overlay"), PaymentAlertsMod::render);

        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) ->
            dispatcher.register(ClientCommandManager.literal("payalert")
                .then(ClientCommandManager.literal("test")
                    .then(ClientCommandManager.argument("amount", DoubleArgumentType.doubleArg(0))
                        .executes(ctx -> {
                            trigger("TestPlayer", DoubleArgumentType.getDouble(ctx, "amount"));
                            return 1;
                        })))
                .then(ClientCommandManager.literal("sound")
                    .executes(ctx -> {
                        soundOn = !soundOn;
                        ctx.getSource().sendFeedback(Text.literal("Payment Alerts sound: " + (soundOn ? "ON" : "OFF")));
                        return 1;
                    }))));
    }

    private static void handle(String raw) {
        String text = raw.replaceAll("§.", "");
        long now = System.currentTimeMillis();
        if (text.equals(lastText) && now - lastTextTime < 250) return;
        for (int i = 0; i < PATTERNS.length; i++) {
            Matcher m = PATTERNS[i].matcher(text);
            if (!m.find()) continue;
            String name, num, suf;
            if (i == 1) { num = m.group(1); suf = m.group(2); name = m.group(3); }
            else        { name = m.group(1); num = m.group(2); suf = m.group(3); }
            double amount;
            try { amount = Double.parseDouble(num.replace(",", "")); } catch (NumberFormatException e) { return; }
            if (suf != null) {
                switch (suf.toLowerCase()) {
                    case "k" -> amount *= 1e3;
                    case "m" -> amount *= 1e6;
                    case "b" -> amount *= 1e9;
                    case "t" -> amount *= 1e12;
                    default -> { }
                }
            }
            lastText = text; lastTextTime = now;
            trigger(name, amount);
            return;
        }
    }

    private static int tier(double a) {
        if (a >= 10_000_000) return 5;
        if (a >= 1_000_000) return 4;
        if (a >= 100_000) return 3;
        if (a >= 10_000) return 2;
        if (a >= 1_000) return 1;
        return 0;
    }

    private static int tierColor(int tier, long now) {
        return switch (tier) {
            case 0 -> 0xAAAAAA;
            case 1 -> 0x55FF55;
            case 2 -> 0x55AAFF;
            case 3 -> 0xB84DFF;
            case 4 -> 0xFFC800;
            default -> Color.HSBtoRGB((now % 1200) / 1200f, 0.85f, 1f) & 0xFFFFFF;
        };
    }

    private static int randomColor(int tier) {
        if (tier == 5 || RNG.nextInt(3) == 0) return Color.HSBtoRGB(RNG.nextFloat(), 0.85f, 1f) & 0xFFFFFF;
        return tierColor(tier, System.currentTimeMillis());
    }

    private static int col(float alpha, int rgb) {
        int a = Math.max(0, Math.min(255, (int) alpha));
        return (a << 24) | (rgb & 0xFFFFFF);
    }

    private static String fmt(double a) {
        if (a >= 1e12) return String.format("%.2fT", a / 1e12);
        if (a >= 1e9) return String.format("%.2fB", a / 1e9);
        if (a >= 1e6) return String.format("%.2fM", a / 1e6);
        if (a >= 1e3) return String.format("%.1fK", a / 1e3);
        return String.format("%.0f", a);
    }

    private static float clamp01(float x) { return Math.max(0f, Math.min(1f, x)); }
    private static float easeOutCubic(float x) { float p = 1 - x; return 1 - p * p * p; }
    private static float easeOutBack(float x) {
        float c1 = 1.70158f, c3 = c1 + 1;
        return 1 + c3 * (float) Math.pow(x - 1, 3) + c1 * (float) Math.pow(x - 1, 2);
    }

    private static void centered(DrawContext ctx, TextRenderer tr, String s, int y, int color, boolean shadow) {
        ctx.drawText(tr, s, -tr.getWidth(s) / 2, y, color, shadow);
    }

    private static void playSound(SoundEvent ev, float pitch, float volume) {
        if (!soundOn) return;
                MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player != null) mc.player.playSound(ev, volume, pitch);
    }

    private static void trigger(String name, double amount) {
        MinecraftClient mc = MinecraftClient.getInstance();
        mc.execute(() -> {
            long now = System.currentTimeMillis();
            int tier = tier(amount);
            int w = mc.getWindow().getScaledWidth(), h = mc.getWindow().getScaledHeight();
            Alert a = new Alert(name, amount, now, tier, w / 2f, h * 0.25f);
            alerts.add(a);

            switch (tier) {
                case 0 -> playSound(SoundEvents.ENTITY_EXPERIENCE_ORB_PICKUP, 1.2f, 0.8f);
                case 1 -> { playSound(SoundEvents.ENTITY_EXPERIENCE_ORB_PICKUP, 1.0f, 1f); playSound(SoundEvents.ENTITY_PLAYER_LEVELUP, 1.6f, 0.4f); }
                case 2 -> playSound(SoundEvents.ENTITY_PLAYER_LEVELUP, 1.2f, 0.8f);
                case 3 -> { playSound(SoundEvents.UI_TOAST_CHALLENGE_COMPLETE, 1.0f, 1f); playSound(SoundEvents.ENTITY_PLAYER_LEVELUP, 0.9f, 0.6f); }
                case 4 -> { playSound(SoundEvents.UI_TOAST_CHALLENGE_COMPLETE, 1.0f, 1f); playSound(SoundEvents.ENTITY_FIREWORK_ROCKET_LARGE_BLAST, 1.0f, 1f); }
                default -> {
                    playSound(SoundEvents.UI_TOAST_CHALLENGE_COMPLETE, 0.8f, 1f);
                    playSound(SoundEvents.ENTITY_FIREWORK_ROCKET_LARGE_BLAST, 0.8f, 1f);
                    playSound(SoundEvents.ENTITY_PLAYER_LEVELUP, 0.6f, 1f);
                }
            }

            for (int i = 0; i <= tier; i++)
                rings.add(new Ring(now + i * 130L, randomColor(tier), 90 + tier * 55 + i * 25, a.cx, a.cy));

            if (tier >= 2) flashes.add(new Flash(now, tierColor(tier, now), 0.6f + tier * 0.08f, tier == 5));
            if (tier >= 4) { flashes.add(new Flash(now + 300, tierColor(tier, now), 0.7f, tier == 5)); flashes.add(new Flash(now + 600, tierColor(tier, now), 0.7f, tier == 5)); }
            if (tier == 5) flashes.add(new Flash(now + 900, 0xFFFFFF, 0.8f, true));

            int sparks = 20 + tier * 28;
            for (int i = 0; i < sparks; i++) {
                double ang = RNG.nextDouble() * Math.PI * 2, sp = 50 + RNG.nextDouble() * (110 + tier * 60);
                addParticle(0, a.cx, a.cy, (float) (Math.cos(ang) * sp), (float) (Math.sin(ang) * sp) - 30, 90, 0.8f + RNG.nextFloat() * 0.9f,
                    2 + RNG.nextInt(2 + tier / 2), randomColor(tier), 0);
            }

            if (tier >= 2) {
                int conf = 25 + tier * 25;
                for (int i = 0; i < conf; i++) {
                    boolean left = (i & 1) == 0;
                    float vx = (left ? -1 : 1) * (60 + RNG.nextFloat() * 200);
                    addParticle(1, a.cx + (left ? -90 : 90), a.cy, vx, -90 - RNG.nextFloat() * 170, 150, 2.2f + RNG.nextFloat() * 1.5f,
                        3 + RNG.nextInt(3), Color.HSBtoRGB(RNG.nextFloat(), 0.8f, 1f) & 0xFFFFFF, 0);
                }
            }

            if (tier >= 3) {
                int coins = tier == 3 ? 40 : tier == 4 ? 110 : 200;
                for (int i = 0; i < coins; i++) {
                    addParticle(2, RNG.nextFloat() * w, -10 - RNG.nextFloat() * 40, (RNG.nextFloat() - 0.5f) * 30, 60 + RNG.nextFloat() * 90,
                        110, 9f, 7, tier == 5 ? (Color.HSBtoRGB(RNG.nextFloat(), 0.8f, 1f) & 0xFFFFFF) : 0xFFC800, RNG.nextFloat() * 2.0f);
                }
            }

            if (tier >= 4) {
                int shows = 3 + (tier - 4) * 6;
                for (int i = 0; i < shows; i++)
                    bursts.add(new Burst(now + 250 + i * (tier == 5 ? 170L : 330L), w * (0.12f + RNG.nextFloat() * 0.76f),
                        h * (0.08f + RNG.nextFloat() * 0.42f), randomColor(tier)));
            }
        });
    }

    private static void addParticle(int type, float x, float y, float vx, float vy, float g, float life, int size, int color, float delay) {
        if (particles.size() >= MAX_PARTICLES) return;
        particles.add(new Particle(type, x, y, vx, vy, g, life, size, color, delay));
    }

    private static void render(DrawContext ctx, RenderTickCounter tc) {
        long now = System.currentTimeMillis();
        float dt = Math.min((now - lastFrame) / 1000f, 0.05f);
        lastFrame = now;
        if (alerts.isEmpty() && particles.isEmpty() && rings.isEmpty() && bursts.isEmpty() && flashes.isEmpty()) return;

        MinecraftClient mc = MinecraftClient.getInstance();
        TextRenderer tr = mc.textRenderer;
        int w = ctx.getScaledWindowWidth(), h = ctx.getScaledWindowHeight();

        alerts.removeIf(a -> now - a.start > a.duration);

        for (Iterator<Flash> it = flashes.iterator(); it.hasNext();) {
            Flash f = it.next();
            float t = (now - f.start) / 450f;
            if (t < 0) continue;
            if (t > 1) { it.remove(); continue; }
            float k = (1 - t) * (1 - t);
            ctx.fill(0, 0, w, h, col(f.strength * 95 * k, f.rainbow ? tierColor(5, now) : f.color));
        }

        for (Alert a : alerts) {
            float age = now - a.start;
            if (a.tier >= 3 && age < 2400) {
                float k = 1 - age / 2400f;
                int rays = 12 + a.tier * 2;
                int len = Math.max(w, h);
                for (int i = 0; i < rays; i++) {
                    float ang = (float) (now / 1500.0 + i * Math.PI * 2 / rays);
                    int c = a.tier == 5 ? (Color.HSBtoRGB(i / (float) rays, 0.8f, 1f) & 0xFFFFFF) : tierColor(a.tier, now);
                    ctx.getMatrices().pushMatrix();
                    ctx.getMatrices().translate(a.cx, a.cy);
                    ctx.getMatrices().rotate(ang);
                    ctx.fill(0, -14, len, 14, col(26 * k, c));
                    ctx.fill(0, -5, len, 5, col(46 * k, c));
                    ctx.getMatrices().popMatrix();
                }
            }
            if (a.tier >= 4) {
                float fadeA = clamp01(Math.min(age / 300f, (a.duration - age) / 600f));
                float pulse = 0.65f + 0.35f * (float) Math.sin(now / 120.0);
                for (int i = 0; i < 14; i++) {
                    float f = 1 - i / 14f;
                    int al = (int) (120 * f * f * fadeA * pulse);
                    if (al < 2) continue;
                    int c = col(al, a.tier == 5 ? tierColor(5, now + i * 60L) : tierColor(a.tier, now));
                    int o = i * 2;
                    ctx.fill(o, o, w - o, o + 2, c);
                    ctx.fill(o, h - o - 2, w - o, h - o, c);
                    ctx.fill(o, o + 2, o + 2, h - o - 2, c);
                    ctx.fill(w - o - 2, o + 2, w - o, h - o - 2, c);
                }
            }
        }

        for (Iterator<Ring> it = rings.iterator(); it.hasNext();) {
            Ring r = it.next();
            float t = (now - r.start) / 1000f;
            if (t < 0) continue;
            if (t > 1) { it.remove(); continue; }
            float rad = r.maxR * easeOutCubic(t);
            int a = (int) (210 * (1 - t));
            int th = Math.max(1, (int) (4 * (1 - t)));
            int n = (int) Math.max(48, rad * 0.9f);
            for (int k = 0; k < n; k++) {
                double ang = Math.PI * 2 * k / n;
                int x = (int) (r.cx + Math.cos(ang) * rad), y = (int) (r.cy + Math.sin(ang) * rad);
                ctx.fill(x, y, x + th, y + th, col(a, r.color));
            }
        }

        for (Iterator<Burst> it = bursts.iterator(); it.hasNext();) {
            Burst b = it.next();
            if (now < b.at) continue;
            it.remove();
            int count = 40 + RNG.nextInt(30);
            for (int i = 0; i < count; i++) {
                double ang = Math.PI * 2 * i / count + RNG.nextDouble() * 0.2, sp = 50 + RNG.nextDouble() * 90;
                addParticle(3, b.x, b.y, (float) (Math.cos(ang) * sp), (float) (Math.sin(ang) * sp), 55, 1.0f + RNG.nextFloat() * 0.7f, 2,
                    RNG.nextInt(4) == 0 ? 0xFFFFFF : b.color, 0);
            }
            rings.add(new Ring(now, b.color, 55, b.x, b.y));
            playSound(SoundEvents.ENTITY_FIREWORK_ROCKET_BLAST, 0.8f + RNG.nextFloat() * 0.5f, 0.6f);
        }

        for (Iterator<Particle> it = particles.iterator(); it.hasNext();) {
            Particle p = it.next();
            if (p.delay > 0) { p.delay -= dt; continue; }
            p.x += p.vx * dt; p.y += p.vy * dt; p.vy += p.g * dt; p.life -= dt; p.phase += dt * (p.type == 2 ? 8f : 12f);
            if (p.type == 0 || p.type == 3) { p.vx -= p.vx * 1.2f * dt; }
            if (p.life <= 0 || p.y > h + 20) { it.remove(); continue; }
            float fade = clamp01(p.life / 0.5f);
            int x = (int) p.x, y = (int) p.y;
            switch (p.type) {
                case 1 -> {
                    int cw = Math.max(1, Math.round(p.size * Math.abs((float) Math.cos(p.phase))));
                    ctx.fill(x, y, x + cw, y + p.size + 2, col(255 * fade, p.color));
                }
                case 2 -> {
                    int cw = Math.max(1, Math.round(7 * Math.abs((float) Math.cos(p.phase))));
                    ctx.fill(x, y, x + cw, y + 7, col(255 * fade, p.color));
                    if (cw > 3) ctx.fill(x + 1, y + 1, x + cw - 1, y + 6, col(210 * fade, 0xFFF2A0));
                }
                case 3 -> {
                    for (int k = 1; k <= 2; k++) {
                        int tx = (int) (p.x - p.vx * 0.016f * k * 2), ty = (int) (p.y - p.vy * 0.016f * k * 2);
                        ctx.fill(tx, ty, tx + 2, ty + 2, col(110 * fade / k, p.color));
                    }
                    ctx.fill(x - 1, y - 1, x + 3, y + 3, col(70 * fade, p.color));
                    ctx.fill(x, y, x + 2, y + 2, col(255 * fade, p.color));
                }
                default -> {
                    ctx.fill(x - 1, y - 1, x + p.size + 1, y + p.size + 1, col(70 * fade, p.color));
                    ctx.fill(x, y, x + p.size, y + p.size, col(255 * fade, p.color));
                }
            }
        }

        int idx = 0;
        for (Alert a : alerts) {
            float age = now - a.start;
            float t = age / a.duration;
            int tier = a.tier;
            int color = tierColor(tier, now);

            float enter = clamp01(age / 450f);
            float scale = easeOutBack(enter) * (1f + tier * 0.12f);
            float exit = t > 0.8f ? (t - 0.8f) / 0.2f : 0f;
            scale *= 1f + exit * 0.25f;
            float alpha = 255 * (1 - exit);
            if (alpha < 8) { idx++; continue; }

            float wobble = (tier >= 2 && age < 700) ? (float) Math.sin(age / 40f) * 0.12f * (1 - age / 700f) : 0f;
            float shakeAmp = 0f;
            if (tier >= 3 && age < 900) shakeAmp = 5f * (tier - 2) * (1 - age / 900f);
            if (tier == 5) shakeAmp = Math.max(shakeAmp, 1.2f);
            float sx = (RNG.nextFloat() - 0.5f) * 2 * shakeAmp, sy = (RNG.nextFloat() - 0.5f) * 2 * shakeAmp;
            float bob = tier >= 1 ? (float) Math.sin(now / 280.0) * 2f : 0f;

            float cx = a.cx + sx, cy = a.cy + idx * (76 + tier * 8) + bob + sy;
            int bw = 110 + tier * 14, bh = 28;

            ctx.getMatrices().pushMatrix();
            ctx.getMatrices().translate(cx, cy);
            ctx.getMatrices().rotate(wobble);
            ctx.getMatrices().scale(scale, scale);

            for (int i = 4; i >= 1; i--)
                ctx.fill(-bw - i * 3, -bh - i * 3, bw + i * 3, bh + i * 3, col(alpha * (0.05f + 0.02f * tier) * (5 - i), color));
            ctx.fill(-bw - 2, -bh - 2, bw + 2, bh + 2, col(alpha * 0.95f, color));
            ctx.fill(-bw, -bh, bw, bh, col(alpha * 0.88f, 0x0B0B14));
            ctx.fill(-bw, bh - 3, bw, bh, col(alpha * 0.85f, color));

            if (tier >= 1) {
                float sw = -bw + ((age % 1400f) / 1400f) * (2 * bw + 60) - 30;
                int x1 = (int) Math.max(-bw, sw), x2 = (int) Math.min(bw, sw + 16);
                if (x2 > x1) ctx.fill(x1, -bh, x2, bh - 3, col(alpha * 0.18f, 0xFFFFFF));
            }

            centered(ctx, tr, LABELS[tier], -bh + 5, col(alpha, color), true);

            double shown = tier >= 1 ? a.amount * easeOutCubic(clamp01(age / 900f)) : a.amount;
            String amt = "+$" + fmt(shown);
            ctx.getMatrices().pushMatrix();
            ctx.getMatrices().scale(2.4f, 2.4f);
            int ay = -5;
            boolean glitch = tier >= 4 && (age < 500 || (now / 130) % 11 == 0);
            if (glitch) {
                int gx = RNG.nextInt(7) - 3;
                centered(ctx, tr, amt, ay, col(alpha * 0.7f, 0xFF3355), false);
                ctx.getMatrices().translate(gx, 0);
                centered(ctx, tr, amt, ay, col(alpha * 0.7f, 0x33FFFF), false);
                ctx.getMatrices().translate(-gx, 0);
            }
            if (tier >= 2) {
                for (int[] o : new int[][]{{-1, 0}, {1, 0}, {0, -1}, {0, 1}}) {
                    ctx.getMatrices().translate(o[0], o[1]);
                    centered(ctx, tr, amt, ay, col(alpha * 0.35f, color), false);
                    ctx.getMatrices().translate(-o[0], -o[1]);
                }
            }
            if (tier == 5) {
                int x0 = -tr.getWidth(amt) / 2;
                for (int i = 0; i < amt.length(); i++) {
                    String ch = String.valueOf(amt.charAt(i));
                    int c = Color.HSBtoRGB(((now % 1200) / 1200f + i * 0.09f) % 1f, 0.85f, 1f) & 0xFFFFFF;
                    ctx.drawText(tr, ch, x0, ay, col(alpha, c), true);
                    x0 += tr.getWidth(ch);
                }
            } else {
                centered(ctx, tr, amt, ay, col(alpha, tier == 0 ? 0xFFFFFF : color), true);
            }
            ctx.getMatrices().popMatrix();

            centered(ctx, tr, "from " + a.name, 14, col(alpha, 0xFFFFFF), true);

            ctx.getMatrices().popMatrix();

            if (tier >= 2 && age < a.duration * 0.7f && RNG.nextInt(2) == 0) {
                float px = cx + (RNG.nextFloat() * 2 - 1) * bw * scale, py = cy + (RNG.nextFloat() * 2 - 1) * bh * scale;
                addParticle(0, px, py, (RNG.nextFloat() - 0.5f) * 40, -20 - RNG.nextFloat() * 40, 20, 0.6f, 2, randomColor(tier), 0);
            }
            idx++;
        }
    }

    private static class Alert {
        final String name; final double amount; final long start; final int tier; final float cx, cy; final long duration;
        Alert(String n, double amt, long s, int t, float cx, float cy) {
            name = n; amount = amt; start = s; tier = t; this.cx = cx; this.cy = cy; duration = 3500L + t * 500L;
        }
    }

    private static class Particle {
        final int type, size, color; float x, y, vx, vy, g, life, delay, phase;
        Particle(int type, float x, float y, float vx, float vy, float g, float life, int size, int color, float delay) {
            this.type = type; this.x = x; this.y = y; this.vx = vx; this.vy = vy; this.g = g; this.life = life;
            this.size = size; this.color = color; this.delay = delay; this.phase = RNG.nextFloat() * 6.28f;
        }
    }

    private static class Ring {
        final long start; final int color; final float maxR, cx, cy;
        Ring(long s, int c, float r, float cx, float cy) { start = s; color = c; maxR = r; this.cx = cx; this.cy = cy; }
    }

    private static class Burst {
        final long at; final float x, y; final int color;
        Burst(long at, float x, float y, int c) { this.at = at; this.x = x; this.y = y; color = c; }
    }

    private static class Flash {
        final long start; final int color; final float strength; final boolean rainbow;
        Flash(long s, int c, float st, boolean r) { start = s; color = c; strength = st; rainbow = r; }
    }
}

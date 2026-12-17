package com.jagat.clippy.scheduler;

import com.jagat.clippy.companion.CompanionStageManager;
import com.jagat.clippy.dialogue.CloudBhaiDialogueService;
import com.jagat.clippy.voice.CloudVoiceService;
import jakarta.annotation.PreDestroy;
import javafx.application.Platform;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Lazy;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.awt.AWTException;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.EventQueue;
import java.awt.GradientPaint;
import java.awt.Graphics2D;
import java.awt.MenuItem;
import java.awt.PopupMenu;
import java.awt.RenderingHints;
import java.awt.SystemTray;
import java.awt.TrayIcon;
import java.awt.geom.Path2D;
import java.awt.image.BufferedImage;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Fires the hydration companion every 30 minutes and provides the Windows system-tray menu.
 * <p>
 * {@code @Lazy(false)} is required: the app runs with global lazy initialisation, and a lazy bean
 * would never be instantiated, so its {@code @Scheduled} method would never be registered.
 */
@Slf4j
@Component
@Lazy(false)
@RequiredArgsConstructor
public class HydrationScheduler {

    private static final Duration SNOOZE = Duration.ofHours(1);
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("hh:mm a");

    private final CloudBhaiDialogueService dialogueService;
    private final CloudVoiceService voiceService;
    private final CompanionStageManager stageManager;
    private final ConfigurableApplicationContext context;

    private final ExecutorService workers = Executors.newVirtualThreadPerTaskExecutor();
    private final AtomicBoolean triggerInFlight = new AtomicBoolean();
    private volatile Instant snoozedUntil = Instant.EPOCH;
    private TrayIcon trayIcon;

    // ------------------------------------------------------------------ scheduling

    @Scheduled(initialDelay = 4000, fixedRate = 1800000)
    public void scheduledReminder() {
        if (Instant.now().isBefore(snoozedUntil)) {
            log.info("Bhai is snoozed until {} - skipping reminder", formatTime(snoozedUntil));
            return;
        }
        triggerNow();
    }

    /** Pre-fetches dialogue (and voice audio) on a virtual thread, then walks Bhai on screen. */
    public void triggerNow() {
        if (!triggerInFlight.compareAndSet(false, true)) {
            log.info("A reminder is already being prepared - ignoring trigger");
            return;
        }
        workers.submit(() -> {
            try {
                String dialogue = dialogueService.generateDialogue();
                voiceService.prefetch(dialogue);
                stageManager.showCompanion(dialogue);
            } catch (Exception e) {
                log.error("Failed to trigger companion", e);
                stageManager.showCompanion(CloudBhaiDialogueService.FALLBACK_DIALOGUE);
            } finally {
                triggerInFlight.set(false);
            }
        });
    }

    public void snooze() {
        snoozedUntil = Instant.now().plus(SNOOZE);
        stageManager.dismiss();
        String until = formatTime(snoozedUntil);
        log.info("Bhai snoozed until {}", until);
        notifyTray("Bhai snoozed", "Theek hai bro, " + until + " tak aaram. Phir paani!");
    }

    // ------------------------------------------------------------------ system tray

    @EventListener(ApplicationReadyEvent.class)
    public void installTrayIcon() {
        EventQueue.invokeLater(() -> {
            if (!SystemTray.isSupported()) {
                log.warn("System tray not supported - companion will run on schedule only");
                return;
            }
            PopupMenu menu = new PopupMenu();
            menu.add(menuItem("Trigger Bhai Now", this::triggerNow));
            menu.add(menuItem("Snooze 1 Hour", this::snooze));
            menu.addSeparator();
            menu.add(menuItem("Exit", this::exit));

            trayIcon = new TrayIcon(createWaterDropIcon(), "Clippy Bhai - Paani pi le!", menu);
            trayIcon.setImageAutoSize(true);
            trayIcon.addActionListener(e -> triggerNow()); // double-click
            try {
                SystemTray.getSystemTray().add(trayIcon);
                log.info("Tray icon installed. First reminder in ~4 seconds, then every 30 minutes.");
            } catch (AWTException e) {
                log.warn("Could not add tray icon: {}", e.getMessage());
            }
        });
    }

    private MenuItem menuItem(String label, Runnable action) {
        MenuItem item = new MenuItem(label);
        item.addActionListener(e -> action.run());
        return item;
    }

    private void notifyTray(String caption, String text) {
        TrayIcon icon = trayIcon;
        if (icon != null) {
            EventQueue.invokeLater(() -> icon.displayMessage(caption, text, TrayIcon.MessageType.INFO));
        }
    }

    private void exit() {
        Thread.ofPlatform().name("bhai-exit").start(() -> {
            log.info("Exiting Clippy Bhai. Paani peete rehna!");
            int code = SpringApplication.exit(context, () -> 0);
            Platform.exit();
            System.exit(code);
        });
    }

    /** Renders a glossy water-drop tray icon so no image resource is required. */
    private static BufferedImage createWaterDropIcon() {
        int size = 64;
        BufferedImage image = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = image.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            Path2D drop = new Path2D.Double();
            drop.moveTo(32, 3);
            drop.curveTo(32, 3, 8, 30, 8, 41);
            drop.curveTo(8, 54, 19, 62, 32, 62);
            drop.curveTo(45, 62, 56, 54, 56, 41);
            drop.curveTo(56, 30, 32, 3, 32, 3);
            drop.closePath();

            g.setPaint(new GradientPaint(14, 10, new Color(0x7FE9FF), 50, 60, new Color(0x0066CC)));
            g.fill(drop);
            g.setStroke(new BasicStroke(2.5f));
            g.setColor(new Color(0x003F7F));
            g.draw(drop);

            g.setColor(new Color(255, 255, 255, 190));
            g.fillOval(18, 34, 9, 15);
        } finally {
            g.dispose();
        }
        return image;
    }

    private static String formatTime(Instant instant) {
        return LocalTime.ofInstant(instant, ZoneId.systemDefault()).format(TIME);
    }

    @PreDestroy
    void shutdown() {
        workers.shutdownNow();
        TrayIcon icon = trayIcon;
        if (icon != null && SystemTray.isSupported()) {
            SystemTray.getSystemTray().remove(icon);
        }
    }
}

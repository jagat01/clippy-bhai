package com.jagat.clippy.companion;

import com.jagat.clippy.config.CompanionProperties;
import com.jagat.clippy.voice.CloudVoiceService;
import javafx.animation.FadeTransition;
import javafx.animation.Interpolator;
import javafx.animation.ParallelTransition;
import javafx.animation.ScaleTransition;
import javafx.animation.SequentialTransition;
import javafx.animation.TranslateTransition;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.geometry.Rectangle2D;
import javafx.scene.Group;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.effect.DropShadow;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Pane;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.scene.robot.Robot;
import javafx.scene.shape.Polygon;
import javafx.scene.shape.Polyline;
import javafx.scene.shape.Rectangle;
import javafx.stage.Screen;
import javafx.stage.Stage;
import javafx.stage.StageStyle;
import javafx.util.Duration;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.io.InputStream;
import java.util.Objects;

/**
 * Owns the frameless, transparent, always-on-top companion window that sits above the
 * Windows taskbar, and choreographs the GIF walk-in, speech bubble + voice, and walk-out.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class CompanionStageManager {

    private static final double WINDOW_WIDTH = 420;
    private static final double WINDOW_HEIGHT = 450;
    private static final double OFFSCREEN_X = 380;
    private static final Duration WALK_IN = Duration.seconds(2.4);
    private static final Duration WALK_OUT = Duration.seconds(1.8);

    private static final String NEON_CYAN = "#00f0ff";
    private static final String NEON_PINK = "#ff2bd6";

    private static final String BUTTON_STYLE = """
            -fx-background-color: linear-gradient(to right, #ff2bd6, #7b2ff7);
            -fx-background-radius: 20; -fx-text-fill: white; -fx-font-family: 'Segoe UI';
            -fx-font-size: 13px; -fx-font-weight: bold; -fx-padding: 7 18 7 18; -fx-cursor: hand;
            """;
    private static final String BUTTON_HOVER_STYLE = BUTTON_STYLE
            + "-fx-background-color: linear-gradient(to right, #ff5ce1, #9a5bff);";

    private enum State { HIDDEN, WALKING_IN, TALKING, WALKING_OUT }

    private final CloudVoiceService voiceService;
    private final CompanionProperties properties;

    // ---- FX-thread-confined state
    private Stage ownerStage;
    private Stage stage;
    private VBox container;
    private ImageView imageView;
    private VBox bubble;
    private Label dialogueLabel;
    private State state = State.HIDDEN;
    private volatile boolean busy;

    /** True while the companion is on screen or animating. */
    public boolean isBusy() {
        return busy;
    }

    /** Walks the character in, then shows the bubble and speaks {@code dialogue}. */
    public void showCompanion(String dialogue) {
        Platform.runLater(() -> doShow(dialogue));
    }

    /** Walks the character out and hides the window. */
    public void dismiss() {
        Platform.runLater(this::doDismiss);
    }

    // ------------------------------------------------------------------ choreography

    private void doShow(String dialogue) {
        ensureStage();
        switch (state) {
            case TALKING -> {
                // Already on screen: just refresh the line.
                voiceService.stop();
                dialogueLabel.setText(dialogue);
                voiceService.speak(dialogue, null);
            }
            case WALKING_IN -> log.debug("Companion already walking in - ignoring trigger");
            case HIDDEN, WALKING_OUT -> walkIn(dialogue);
        }
    }

    private void walkIn(String dialogue) {
        state = State.WALKING_IN;
        busy = true;

        bubble.setVisible(false);
        bubble.setOpacity(0);
        imageView.setScaleX(1);
        container.setTranslateX(OFFSCREEN_X);

        positionStage();
        if (!stage.isShowing()) {
            stage.show();
        }
        stage.toFront();

        TranslateTransition walk = new TranslateTransition(WALK_IN, container);
        walk.setFromX(OFFSCREEN_X);
        walk.setToX(0);
        walk.setInterpolator(Interpolator.LINEAR);
        walk.setOnFinished(e -> revealBubble(dialogue));
        walk.play();
    }

    private void revealBubble(String dialogue) {
        state = State.TALKING;
        dialogueLabel.setText(dialogue);
        bubble.setOpacity(0);
        bubble.setScaleX(0.6);
        bubble.setScaleY(0.6);
        bubble.setVisible(true);

        FadeTransition fade = new FadeTransition(Duration.millis(280), bubble);
        fade.setToValue(1);
        ScaleTransition pop = new ScaleTransition(Duration.millis(200), bubble);
        pop.setToX(1.06);
        pop.setToY(1.06);
        pop.setInterpolator(Interpolator.EASE_OUT);
        ScaleTransition settle = new ScaleTransition(Duration.millis(120), bubble);
        settle.setToX(1);
        settle.setToY(1);
        settle.setInterpolator(Interpolator.EASE_IN);
        new ParallelTransition(fade, new SequentialTransition(pop, settle)).play();

        voiceService.speak(dialogue, null);
    }

    private void doDismiss() {
        if (stage == null || state == State.HIDDEN || state == State.WALKING_OUT) {
            return;
        }
        state = State.WALKING_OUT;
        voiceService.stop();

        FadeTransition fade = new FadeTransition(Duration.millis(180), bubble);
        fade.setToValue(0);
        fade.setOnFinished(e -> {
            bubble.setVisible(false);
            imageView.setScaleX(-1); // Flip horizontally so character faces right

            TranslateTransition walkOut = new TranslateTransition(WALK_OUT, container);
            walkOut.setFromX(container.getTranslateX());
            walkOut.setToX(OFFSCREEN_X);
            walkOut.setInterpolator(Interpolator.EASE_IN);
            walkOut.setOnFinished(done -> {
                if (state == State.WALKING_OUT) {
                    stage.hide();
                    state = State.HIDDEN;
                    busy = false;
                    imageView.setScaleX(1); // Reset orientation for next walk-in
                    container.setTranslateX(OFFSCREEN_X);
                }
            });
            walkOut.play();
        });
        fade.play();
    }

    // ------------------------------------------------------------------ window construction

    private void ensureStage() {
        if (stage != null) {
            return;
        }
        // Invisible 1px utility owner keeps the companion out of the Windows taskbar / Alt-Tab.
        ownerStage = new Stage(StageStyle.UTILITY);
        ownerStage.setOpacity(0);
        ownerStage.setWidth(1);
        ownerStage.setHeight(1);

        stage = new Stage(StageStyle.TRANSPARENT);
        stage.initOwner(ownerStage);
        stage.setAlwaysOnTop(true);
        stage.setResizable(false);
        stage.setTitle("Bhai");

        Image gifImage = loadCharacterGif();
        imageView = new ImageView(gifImage);
        imageView.setFitWidth(220);
        imageView.setPreserveRatio(true);
        imageView.setSmooth(true);

        bubble = buildBubble();
        bubble.setVisible(false);

        container = new VBox(8, bubble, imageView);
        container.setAlignment(Pos.BOTTOM_RIGHT);
        container.setPadding(new Insets(10, 16, 10, 16));
        container.setPrefSize(WINDOW_WIDTH, WINDOW_HEIGHT);
        container.setMaxSize(WINDOW_WIDTH, WINDOW_HEIGHT);

        Pane root = new Pane(container);
        root.setPrefSize(WINDOW_WIDTH, WINDOW_HEIGHT);
        root.setStyle("-fx-background-color: transparent;");
        root.setClip(new Rectangle(WINDOW_WIDTH, WINDOW_HEIGHT));

        Scene scene = new Scene(root, WINDOW_WIDTH, WINDOW_HEIGHT, Color.TRANSPARENT);
        stage.setScene(scene);
        positionStage();
    }

    private Image loadCharacterGif() {
        String configured = properties.characterGif();
        String[] candidates = {
                configured,
                "/Surprise What Sticker by Salman Khan Films.gif",
                "/salman_3d_walk.gif",
                "/assets/salman_3d_walk.gif"
        };

        for (String path : candidates) {
            if (path == null || path.isBlank()) continue;
            String resPath = path.startsWith("/") ? path : "/" + path;
            InputStream stream = getClass().getResourceAsStream(resPath);
            if (stream != null) {
                log.info("Loading companion GIF from: {}", resPath);
                return new Image(stream);
            }
        }

        throw new IllegalStateException("No animated GIF found in src/main/resources! Checked: " + String.join(", ", candidates));
    }

    private VBox buildBubble() {
        Label header = new Label("BHAI SAYS");
        header.setStyle("-fx-text-fill: " + NEON_PINK + "; -fx-font-family: 'Segoe UI'; "
                + "-fx-font-size: 11px; -fx-font-weight: bold;");

        dialogueLabel = new Label();
        dialogueLabel.setWrapText(true);
        dialogueLabel.setMaxWidth(236);
        dialogueLabel.setStyle("-fx-text-fill: #f5f5ff; -fx-font-family: 'Segoe UI'; "
                + "-fx-font-size: 15px; -fx-font-weight: bold;");

        Button dismissButton = new Button("Pi Liya Bhai! \uD83D\uDC4D");
        dismissButton.setStyle(BUTTON_STYLE);
        dismissButton.setOnMouseEntered(e -> dismissButton.setStyle(BUTTON_HOVER_STYLE));
        dismissButton.setOnMouseExited(e -> dismissButton.setStyle(BUTTON_STYLE));
        dismissButton.setOnAction(e -> doDismiss());
        dismissButton.setFocusTraversable(false);

        HBox buttonRow = new HBox(dismissButton);
        buttonRow.setAlignment(Pos.CENTER_RIGHT);

        VBox card = new VBox(8, header, dialogueLabel, buttonRow);
        card.setPadding(new Insets(14, 16, 14, 16));
        card.setPrefWidth(270);
        card.setStyle("""
                -fx-background-color: linear-gradient(to bottom right, rgba(22,14,44,0.96), rgba(6,6,18,0.96));
                -fx-background-radius: 18; -fx-border-color: %s; -fx-border-width: 2; -fx-border-radius: 18;
                """.formatted(NEON_CYAN));
        DropShadow cyanGlow = new DropShadow(20, Color.web(NEON_CYAN, 0.85));
        cyanGlow.setSpread(0.18);
        DropShadow pinkGlow = new DropShadow(32, Color.web(NEON_PINK, 0.45));
        pinkGlow.setInput(cyanGlow);
        card.setEffect(pinkGlow);

        // Tail pointing down-right towards Salman's head in the GIF.
        Polygon tailFill = new Polygon(0, 0, 30, 0, 44, 30);
        tailFill.setFill(Color.rgb(8, 8, 20, 0.96));
        Polyline tailEdge = new Polyline(0, 0, 44, 30, 30, 0);
        tailEdge.setStroke(Color.web(NEON_CYAN));
        tailEdge.setStrokeWidth(2);
        Group tail = new Group(tailFill, tailEdge);
        tail.setTranslateY(-3);
        HBox tailRow = new HBox(tail);
        tailRow.setAlignment(Pos.TOP_RIGHT);
        tailRow.setPadding(new Insets(0, 45, 0, 0));

        return new VBox(card, tailRow);
    }

    private void positionStage() {
        Screen screen = activeScreen();
        // Visual bounds exclude the Windows taskbar, so the window sits right above it.
        Rectangle2D bounds = screen.getVisualBounds();
        double x = bounds.getMaxX() - WINDOW_WIDTH - 8;
        double y = bounds.getMaxY() - WINDOW_HEIGHT;

        ownerStage.setX(bounds.getMaxX() - 2);
        ownerStage.setY(bounds.getMaxY() - 2);
        if (!ownerStage.isShowing()) {
            ownerStage.show();
        }
        stage.setX(x);
        stage.setY(y);
        log.info("Companion window placed at ({}, {}) on screen {}", (int) x, (int) y, bounds);
    }

    /** The screen under the mouse pointer (where the user is looking), or the primary screen. */
    private static Screen activeScreen() {
        try {
            var mouse = new Robot().getMousePosition();
            var screens = Screen.getScreensForRectangle(mouse.getX(), mouse.getY(), 1, 1);
            if (!screens.isEmpty()) {
                return screens.getFirst();
            }
        } catch (RuntimeException e) {
            log.debug("Could not read mouse position: {}", e.getMessage());
        }
        return Screen.getPrimary();
    }
}

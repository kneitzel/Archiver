package de.neitzel.archiver.ui;

import de.neitzel.archiver.archive.ArchiveDatabase.Account;
import de.neitzel.archiver.archive.ArchiveDatabase.Profile;
import de.neitzel.archiver.archive.ArchiveDatabase.Source;
import de.neitzel.archiver.archive.MailAccounts;
import de.neitzel.archiver.archive.MailAccounts.Phase;
import de.neitzel.archiver.core.LocalArchive;
import de.neitzel.fx.i18n.Localizer;
import de.neitzel.fx.view.ViewLoader;
import de.neitzel.fx.view.ViewModelContext;
import de.neitzel.injection.ApplicationContext;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import javafx.application.Platform;
import javafx.scene.Parent;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.DialogPane;
import javafx.scene.control.ComboBox;
import javafx.scene.control.ListView;
import javafx.scene.control.TextField;
import javafx.stage.Stage;
import javafx.stage.Window;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Exercises mail controls behavior using isolated fixtures. */
class MailControlsTest {

    /** Creates the MailControlsTest fixture. */
    MailControlsTest() {}

    /** Temporary directory allocated by JUnit for this test invocation. */
    @TempDir Path temporary;

    /**
     * Starts the JavaFX test toolkit before exercising controls.
     *
     * @throws Exception if fixture setup, the exercised operation or cleanup fails
     */
    @BeforeAll
    static void toolkit() throws Exception {
        FolderContentsSelectionTest.toolkit();
        fx(() -> Platform.setImplicitExit(false));
    }

    /**
     * Verifies that bindings track account connection phase and busy state.
     *
     * @throws Exception if fixture setup, the exercised operation or cleanup fails
     */
    @Test
    void bindingsTrackAccountConnectionPhaseAndBusyState() throws Exception {
        fx(() -> {
            var dialog = new MailDialog(null, null);
            var stage = field(dialog, "window", Stage.class);
            try {
                stage.show();
                var root = stage.getScene().getRoot();
                var busy = dialog.busy;
                var source = dialog.source;
                var phase = dialog.phase;
                assertFalse(root.lookup("#create").isDisabled());
                assertActions(root, false, false, false, false, false);
                @SuppressWarnings("unchecked")
                var accounts = (ListView<Account>) root.lookup("#accounts");
                busy.set(true);
                accounts.getItems().add(new Account(1, "Test", Path.of(".")));
                accounts.getSelectionModel().selectFirst();
                busy.set(false);
                assertActions(root, true, false, false, false, false);

                source.set(new Source("account", imap(0)));
                assertActions(root, true, true, false, false, false);
                phase.set(Phase.ENABLED);
                assertActions(root, true, false, true, false, false);
                source.set(new Source("account", imap(7)));
                assertActions(root, true, false, true, true, false);
                phase.set(Phase.VERIFIED);
                assertActions(root, true, false, true, true, false);
                phase.set(Phase.RELEASED);
                assertActions(root, true, false, true, false, true);
                var confirmation = new FutureTask<Void>(() -> {
                    var pane = Window.getWindows().stream().filter(window -> window != stage && window.isShowing())
                            .map(Window::getScene).filter(java.util.Objects::nonNull)
                            .map(javafx.scene.Scene::getRoot).filter(DialogPane.class::isInstance)
                            .map(DialogPane.class::cast).findFirst().orElseThrow();
                    ((Button) pane.lookupButton(ButtonType.CANCEL)).fire();
                    return null;
                });
                Platform.runLater(confirmation);
                ((Button) root.lookup("#expire")).fire();
                confirmation.get(4, TimeUnit.SECONDS);
                assertFalse(dialog.changed());
                busy.set(true);
                assertTrue(root.lookup("#create").isDisabled());
                assertActions(root, false, false, false, false, false);
                busy.set(false);
                phase.set(Phase.VERIFIED);
                assertActions(root, true, false, true, true, false);
                ((Button) root.lookup("#expire")).fire();
            } finally {
                stage.hide();
            }
        });
    }

    /**
     * Verifies that the mail controls creates and selects the first account.
     *
     * @throws Exception if fixture setup, the exercised operation or cleanup fails
     */
    @Test
    void createsAndSelectsTheFirstAccount() throws Exception {
        try (var archive = new LocalArchive(temporary, false)) {
            archive.refresh();
            var mail = new MailAccounts(archive);
            var created = new java.util.concurrent.CompletableFuture<Account>();
            fx(() -> {
                var dialog = new MailDialog(null, mail);
                var stage = field(dialog, "window", Stage.class);
                var root = stage.getScene().getRoot();
                @SuppressWarnings("unchecked")
                var accounts = (ListView<Account>) root.lookup("#accounts");
                accounts.getSelectionModel().selectedItemProperty().addListener((observable, before, after) -> {
                    if (after == null) return;
                    created.complete(after);
                    Platform.runLater(stage::hide);
                });
                var input = new FutureTask<Void>(() -> {
                    var pane = Window.getWindows().stream()
                            .filter(window -> window != stage && window.isShowing())
                            .map(Window::getScene).filter(java.util.Objects::nonNull)
                            .map(javafx.scene.Scene::getRoot).filter(DialogPane.class::isInstance)
                            .map(DialogPane.class::cast).findFirst().orElseThrow();
                    var confirm = pane.getButtonTypes().getFirst();
                    assertTrue(pane.lookupButton(confirm).isDisabled());
                    ((TextField) pane.lookup("#mail-account-name")).setText("Privat");
                    ((TextField) pane.lookup("#mail-account-folder")).setText("Meine Emails/Privat");
                    ((Button) pane.lookupButton(confirm)).fire();
                    return null;
                });
                Platform.runLater(() -> {
                    Platform.runLater(input);
                    ((Button) root.lookup("#create")).fire();
                });
                var timeout = new javafx.animation.PauseTransition(javafx.util.Duration.seconds(6));
                timeout.setOnFinished(event -> {
                    Window.getWindows().stream().filter(window -> window != stage && window.isShowing())
                            .filter(window -> window.getScene().getRoot() instanceof DialogPane)
                            .toList().forEach(Window::hide);
                    stage.hide();
                });
                timeout.play();
                try {
                    stage.showAndWait();
                    input.get(1, TimeUnit.SECONDS);
                    assertTrue(dialog.changed());
                } finally {
                    timeout.stop();
                }
            });
            var account = created.get(1, TimeUnit.SECONDS);
            assertEquals("Privat", account.name());
            assertEquals(List.of(account), mail.accounts());
            assertTrue(Files.isDirectory(temporary.resolve("Meine Emails/Privat")));
        }
    }

    /**
     * Verifies that connection drafts keep protocol bindings and values separate.
     *
     * @throws Exception if fixture setup, the exercised operation or cleanup fails
     */
    @Test
    void connectionDraftsKeepProtocolBindingsAndValuesSeparate() throws Exception {
        fx(() -> {
            var services = new ApplicationContext(ConnectionForm.class);
            services.addSingleton(Localizer.class, MailLanguage.LANGUAGES);
            var fxml = ConnectionForm.class.getResource("ConnectionForm.fxml");
            try (var models = new ViewModelContext();
                 var first = ViewLoader.loadWithDependencies(fxml, new ConnectionForm.Draft(imap(14)), ArchiveViews.dependencies(services), models);
                 var second = ViewLoader.loadWithDependencies(fxml, new ConnectionForm.Draft(null), ArchiveViews.dependencies(services), models)) {
                var firstFields = (ConnectionForm.Fields) first.getViewModel();
                var root = first.getRoot();
                assertFalse(root.lookup("#port").isDisable());
                assertTrue(root.lookup("#account").isDisable());
                assertEquals(14, firstFields.login().profile().days());
                @SuppressWarnings("unchecked")
                var protocol = (ComboBox<String>) root.lookup("#protocol");
                protocol.setValue("JMAP");
                assertTrue(root.lookup("#port").isDisable());
                assertFalse(root.lookup("#account").isDisable());
                var endpoint = (TextField) root.lookup("#endpoint");
                endpoint.setText("https://mail.example.org/.well-known/jmap");
                assertEquals("Bearer", firstFields.login().profile().security());
                assertTrue(second.getRoot().lookup("#account").isDisable());
                assertEquals("", ((TextField) second.getRoot().lookup("#endpoint")).getText());
            }
        });
    }

    /**
     * Creates an IMAP connection profile for the account controls fixture.
     *
     * @param days retention interval in days
     * @return an IMAP connection profile for the account controls fixture
     */
    private static Profile imap(int days) {
        return new Profile("IMAP", "mail.example.org", "person", "", 993, "TLS", List.of(), days);
    }

    /**
     * Asserts the enabled state of each account action in the view.
     *
     * @param root JavaFX subtree containing the controls under test
     * @param configure callback or setting controlling configuration
     * @param activate callback for activating the selected view or row
     * @param check validation to perform before proceeding
     * @param release callback or permission needed to release the operation
     * @param delete action for removing the current selection
     */
    private static void assertActions(Parent root, boolean configure, boolean activate, boolean check,
                                      boolean release, boolean delete) {
        assertEquals(!configure, root.lookup("#configure").isDisable());
        assertEquals(!activate, root.lookup("#activate").isDisable());
        assertEquals(!check, root.lookup("#fetch").isDisable());
        assertEquals(!check, root.lookup("#verify").isDisable());
        assertEquals(!release, root.lookup("#release").isDisable());
        assertEquals(!delete, root.lookup("#revoke").isDisable());
        assertEquals(!delete, root.lookup("#expire").isDisable());
    }

    /**
     * Retrieves the named field of the test subject for binding assertions.
     *
     * @param <T> type of the value produced by the operation
     * @param owner fixture object declaring the field
     * @param name name used to register, select or present the item
     * @param type type name or format discriminator
     * @return the named field of the test subject for binding assertions
     * @throws Exception if fixture setup, the exercised operation or cleanup fails
     */
    private static <T> T field(Object owner, String name, Class<T> type) throws Exception {
        var field = owner.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return type.cast(field.get(owner));
    }

    /**
     * Runs the fixture action on the JavaFX application thread.
     *
     * @param action fixture operation to run on the JavaFX application thread
     * @throws Exception if fixture setup, the exercised operation or cleanup fails
     */
    private static void fx(FxAction action) throws Exception {
        var run = new FutureTask<Void>(() -> {
            action.run();
            return null;
        });
        Platform.runLater(run);
        run.get(12, TimeUnit.SECONDS);
    }

    /** Test callback run on the JavaFX application thread. */
    @FunctionalInterface
    private interface FxAction {
        /**
         * Executes the work supplied by the caller and reports any failure.
         *
         * @throws Exception if fixture setup, the exercised operation or cleanup fails
         */
        void run() throws Exception;
    }
}

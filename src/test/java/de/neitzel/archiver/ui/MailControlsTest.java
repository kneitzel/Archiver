package de.neitzel.archiver.ui;

import de.neitzel.archiver.archive.ArchiveDatabase.Account;
import de.neitzel.archiver.archive.ArchiveDatabase.Profile;
import de.neitzel.archiver.archive.ArchiveDatabase.Source;
import de.neitzel.archiver.archive.MailAccounts.Phase;
import de.neitzel.fx.i18n.Localizer;
import de.neitzel.fx.view.ViewLoader;
import de.neitzel.fx.view.ViewModelContext;
import de.neitzel.injection.ApplicationContext;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import javafx.application.Platform;
import javafx.beans.property.ObjectProperty;
import javafx.beans.property.SimpleBooleanProperty;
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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MailControlsTest {
    @BeforeAll
    static void toolkit() throws Exception {
        FolderContentsSelectionTest.toolkit();
    }

    @Test
    void bindingsTrackAccountConnectionPhaseAndBusyState() throws Exception {
        fx(() -> {
            var dialog = new MailDialog(null, null);
            var stage = field(dialog, "window", Stage.class);
            try {
                stage.show();
                var root = stage.getScene().getRoot();
                var busy = field(dialog, "busy", SimpleBooleanProperty.class);
                var source = property(dialog, "source", Source.class);
                var phase = property(dialog, "phase", Phase.class);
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

    @Test
    void connectionDraftsKeepProtocolBindingsAndValuesSeparate() throws Exception {
        fx(() -> {
            var services = new ApplicationContext(ConnectionForm.class);
            services.addSingleton(Localizer.class, MailLanguage.LANGUAGES);
            var fxml = ConnectionForm.class.getResource("ConnectionForm.fxml");
            try (var models = new ViewModelContext();
                 var first = ViewLoader.load(fxml, new ConnectionForm.Draft(imap(14)), services, models);
                 var second = ViewLoader.load(fxml, new ConnectionForm.Draft(null), services, models)) {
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

    private static Profile imap(int days) {
        return new Profile("IMAP", "mail.example.org", "person", "", 993, "TLS", List.of(), days);
    }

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

    private static <T> T field(Object owner, String name, Class<T> type) throws Exception {
        var field = owner.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return type.cast(field.get(owner));
    }

    @SuppressWarnings("unchecked")
    private static <T> ObjectProperty<T> property(MailDialog dialog, String name, Class<T> type) throws Exception {
        return field(dialog, name, ObjectProperty.class);
    }

    private static void fx(FxAction action) throws Exception {
        var run = new FutureTask<Void>(() -> {
            action.run();
            return null;
        });
        Platform.runLater(run);
        run.get(12, TimeUnit.SECONDS);
    }

    @FunctionalInterface
    private interface FxAction {
        void run() throws Exception;
    }
}

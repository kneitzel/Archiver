package de.neitzel.archiver.preview;

import de.neitzel.archiver.ui.ArchiveWindowController;
import de.neitzel.fxdesigner.preview.PreviewProvider;
import de.neitzel.fxdesigner.preview.PreviewSession;
import de.neitzel.injection.ApplicationContext;

public final class ArchivePreviewProvider implements PreviewProvider<ExampleWindow, ApplicationContext> {
    public Class<ExampleWindow> modelType() { return ExampleWindow.class; }

    public PreviewSession<ExampleWindow, ApplicationContext> open(String id) {
        if (!id.equals("archive-window")) throw new IllegalArgumentException("Unknown example " + id);
        return new Session(new ExampleWindow(), new ApplicationContext(ArchiveWindowController.class));
    }

    private record Session(ExampleWindow model, ApplicationContext context)
            implements PreviewSession<ExampleWindow, ApplicationContext> {
        public void close() { model.releaseWindowControls(); }
    }
}

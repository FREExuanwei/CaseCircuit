package com.casecircuit.attachment.infrastructure;

import java.io.IOException;
import java.io.InputStream;

@FunctionalInterface
public interface AttachmentScanner {
    enum Result { CLEAN, REJECTED, UNAVAILABLE }

    /** CLEAN requires a trustworthy, completed scan of every supplied byte. */
    Result scan(InputStream content) throws IOException;
}

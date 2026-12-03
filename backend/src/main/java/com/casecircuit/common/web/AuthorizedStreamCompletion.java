package com.casecircuit.common.web;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.context.request.async.WebAsyncUtils;

/** MVC resumes an authorized SSE response only to flush its already-open HTTP stream. */
public final class AuthorizedStreamCompletion {
    private static final String MARKER = AuthorizedStreamCompletion.class.getName();

    private AuthorizedStreamCompletion() {}

    public static void mark(HttpServletRequest request) { request.setAttribute(MARKER, Boolean.TRUE); }

    public static boolean matches(HttpServletRequest request) {
        return request.getDispatcherType() == DispatcherType.ASYNC && Boolean.TRUE.equals(request.getAttribute(MARKER))
                && WebAsyncUtils.getAsyncManager(request).hasConcurrentResult();
    }
}

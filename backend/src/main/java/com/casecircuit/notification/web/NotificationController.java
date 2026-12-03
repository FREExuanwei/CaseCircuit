package com.casecircuit.notification.web;

import com.casecircuit.common.infrastructure.Input;
import com.casecircuit.common.infrastructure.PhaseTwoConfiguration;
import com.casecircuit.common.web.ApiResponse;
import com.casecircuit.common.web.AuthorizedStreamCompletion;
import com.casecircuit.common.web.CursorPage;
import com.casecircuit.common.web.RequestIdFilter;
import com.casecircuit.notification.application.NotificationInbox;
import com.casecircuit.notification.domain.NotificationType;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.context.annotation.Profile;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@RestController
@RequestMapping("/api/v1/tenants/{tenantId}/notifications")
@Profile(PhaseTwoConfiguration.PROFILE)
class NotificationController {
    record Unread(long count) {}
    record ReadAll(int updatedCount) {}

    private final NotificationInbox inbox;
    private final NotificationStreams streams;
    private final CursorPage pages;

    NotificationController(NotificationInbox inbox, NotificationStreams streams, CursorPage pages) {
        this.inbox = inbox;
        this.streams = streams;
        this.pages = pages;
    }

    @GetMapping
    CursorPage.Result<NotificationInbox.Item> list(@RequestParam(required = false) Boolean unread,
            @RequestParam(required = false) NotificationType type, @RequestParam(required = false) String cursor,
            @RequestParam(defaultValue = "20") int limit, HttpServletRequest request) {
        var page = pages.request(request, unread + "\n" + type, cursor, limit);
        return page.result(inbox.list(unread, type, page), row -> row.createdAt() + "/" + row.id());
    }

    @GetMapping("/unread-count")
    ApiResponse<Unread> unreadCount(HttpServletRequest request) {
        return reply(new Unread(inbox.unreadCount()), request);
    }

    @PutMapping("/{notificationId}/read")
    ApiResponse<NotificationInbox.Item> read(@PathVariable String notificationId, HttpServletRequest request) {
        return reply(inbox.read(Input.uuid(notificationId)), request);
    }

    @PutMapping("/read-all")
    ApiResponse<ReadAll> readAll(HttpServletRequest request) { return reply(new ReadAll(inbox.readAll()), request); }

    @GetMapping(value = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    ResponseEntity<SseEmitter> stream(HttpServletRequest request) {
        var emitter = streams.open(request.getSession(false));
        AuthorizedStreamCompletion.mark(request);
        return ResponseEntity.ok().contentType(MediaType.TEXT_EVENT_STREAM).cacheControl(CacheControl.noStore())
                .header("X-Accel-Buffering", "no").body(emitter);
    }

    private static <T> ApiResponse<T> reply(T data, HttpServletRequest request) {
        return ApiResponse.of(data, RequestIdFilter.getRequestId(request));
    }
}

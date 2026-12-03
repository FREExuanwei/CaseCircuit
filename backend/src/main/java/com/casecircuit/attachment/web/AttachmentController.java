package com.casecircuit.attachment.web;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;

import com.casecircuit.attachment.application.AttachmentService;
import com.casecircuit.attachment.application.AttachmentService.View;
import com.casecircuit.common.infrastructure.Input;
import com.casecircuit.common.infrastructure.PhaseTwoConfiguration;
import com.casecircuit.common.web.ApiFailure;
import com.casecircuit.common.web.ApiResponse;
import com.casecircuit.common.web.CursorPage;
import com.casecircuit.common.web.RequestIdFilter;
import com.casecircuit.ticket.domain.TicketWorkflow.Visibility;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.context.annotation.Profile;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@Profile(PhaseTwoConfiguration.PROFILE)
@RequestMapping("/api/v1/tenants/{tenantId}/tickets/{ticketId}/attachments")
class AttachmentController {
    private final AttachmentService attachments;
    private final CursorPage pages;

    AttachmentController(AttachmentService attachments, CursorPage pages) {
        this.attachments = attachments;
        this.pages = pages;
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    ResponseEntity<ApiResponse<View>> upload(@PathVariable String ticketId, @RequestParam("file") List<MultipartFile> files,
                                             @RequestParam Visibility visibility, HttpServletRequest request) {
        if (files.size() != 1) throw ApiFailure.invalid("Select one file per upload.");
        var view = attachments.upload(Input.uuid(ticketId), visibility, files.getFirst());
        return ResponseEntity.accepted().location(URI.create(request.getRequestURI() + '/' + view.id()))
                .body(ApiResponse.of(view, RequestIdFilter.getRequestId(request)));
    }

    @GetMapping
    CursorPage.Result<View> list(@PathVariable String ticketId, @RequestParam(required = false) String cursor,
                                 @RequestParam(defaultValue = "20") int limit, HttpServletRequest request) {
        var page = pages.request(request, "attachments", cursor, limit);
        return page.result(attachments.list(Input.uuid(ticketId), page), row -> row.createdAt() + "/" + row.id());
    }

    @GetMapping("/{id}")
    ApiResponse<View> detail(@PathVariable String ticketId, @PathVariable String id, HttpServletRequest request) {
        return ApiResponse.of(attachments.detail(Input.uuid(ticketId), Input.uuid(id)), RequestIdFilter.getRequestId(request));
    }

    @GetMapping("/{id}/content")
    ResponseEntity<InputStreamResource> download(@PathVariable String ticketId, @PathVariable String id) {
        var result = attachments.download(Input.uuid(ticketId), Input.uuid(id));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentLength(result.byteSize())
                .contentType(MediaType.parseMediaType(result.contentType()))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename(result.displayName(), StandardCharsets.UTF_8).build().toString())
                .header("X-Content-Type-Options", "nosniff")
                .header("Content-Security-Policy", "sandbox; default-src 'none'")
                .body(new InputStreamResource(result.content()));
    }

    @DeleteMapping("/{id}")
    ResponseEntity<Void> remove(@PathVariable String ticketId, @PathVariable String id) {
        attachments.remove(Input.uuid(ticketId), Input.uuid(id));
        return ResponseEntity.noContent().build();
    }
}

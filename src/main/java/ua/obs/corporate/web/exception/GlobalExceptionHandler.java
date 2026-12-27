package ua.obs.corporate.web.exception;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.ConstraintViolationException;
import ua.obs.corporate.web.audit.MutationRoutes;
import ua.obs.corporate.web.response.ApiErrorResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.HeuristicCompletionException;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.web.HttpMediaTypeNotAcceptableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.bind.ServletRequestBindingException;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.resource.NoResourceFoundException;
import ua.obs.corporate.domain.exception.RegistryProblem;
import ua.obs.corporate.application.exception.RequestFailure;
import ua.obs.corporate.audit.AuditContext;
import ua.obs.corporate.audit.AuditTrail;
import ua.obs.corporate.audit.CorporateAuditScope;
import ua.obs.corporate.application.access.AccessIdentity;
import org.springframework.security.core.context.SecurityContextHolder;

/** Every error body is JSON with an explicit content type, also for routes that produce images. */
@RestControllerAdvice
public final class GlobalExceptionHandler {
    private static final Logger LOG = LoggerFactory.getLogger(GlobalExceptionHandler.class);
    private final AuditTrail audit;

    public GlobalExceptionHandler(AuditTrail audit) {
        this.audit = audit;
    }

    @ExceptionHandler(AccessDeniedException.class)
    ResponseEntity<ApiErrorResponse> forbidden(Exception ex) {
        return error(403, "ACCESS_DENIED");
    }

    @ExceptionHandler(RequestFailure.class)
    ResponseEntity<ApiErrorResponse> refused(RequestFailure ex) {
        return error(FailureStatus.of(ex), ex.code());
    }

    @ExceptionHandler(RegistryProblem.class)
    ResponseEntity<ApiErrorResponse> domain(RegistryProblem ex) {
        int status = switch (ex.reason()) {
            case INVALID_REQUEST -> 400;
            case NOT_FOUND -> 404;
            default -> 409;
        };
        return error(status, ex.reason().name());
    }

    @ExceptionHandler({MethodArgumentNotValidException.class, HttpMessageNotReadableException.class,
            ServletRequestBindingException.class, MethodArgumentTypeMismatchException.class,
            HandlerMethodValidationException.class, ConstraintViolationException.class})
    ResponseEntity<ApiErrorResponse> invalid(Exception ex) {
        return error(400, "INVALID_REQUEST");
    }

    @ExceptionHandler(DataAccessException.class)
    ResponseEntity<ApiErrorResponse> database(DataAccessException ex) {
        return error(503, "REGISTRY_UNAVAILABLE");
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    ResponseEntity<ApiErrorResponse> method(HttpRequestMethodNotSupportedException ex) {
        return ResponseEntity.status(405).header("Cache-Control", "no-store").contentType(MediaType.APPLICATION_JSON)
                .allow(ex.getSupportedHttpMethods().toArray(HttpMethod[]::new)).body(new ApiErrorResponse("METHOD_NOT_ALLOWED"));
    }

    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    ResponseEntity<ApiErrorResponse> media(HttpMediaTypeNotSupportedException ex) {
        return error(415, "UNSUPPORTED_MEDIA_TYPE");
    }

    @ExceptionHandler(HttpMediaTypeNotAcceptableException.class)
    ResponseEntity<ApiErrorResponse> notAcceptable(HttpMediaTypeNotAcceptableException ex) {
        return error(406, "NOT_ACCEPTABLE");
    }

    @ExceptionHandler(NoResourceFoundException.class)
    ResponseEntity<ApiErrorResponse> missing(Exception ex) {
        return error(404, "NOT_FOUND");
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<ApiErrorResponse> unexpected(Exception ex) {
        if (ex instanceof TransactionSystemException || ex instanceof HeuristicCompletionException)
            return ResponseEntity.status(500).header("Cache-Control", "no-store").contentType(MediaType.APPLICATION_JSON)
                    .body(new ApiErrorResponse("REGISTRY_FAILURE"));
        return error(500, "REGISTRY_FAILURE");
    }

    private ResponseEntity<ApiErrorResponse> error(int status, String code) {
        auditMutableFailure(status, code);
        ResponseEntity.BodyBuilder response = ResponseEntity.status(status).header("Cache-Control", "no-store")
                .contentType(MediaType.APPLICATION_JSON);
        if (status == 401) response.header("WWW-Authenticate", "Bearer");
        return response.body(new ApiErrorResponse(code));
    }

    private void auditMutableFailure(int status, String code) {
        if (!(RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes)) return;
        HttpServletRequest request = attributes.getRequest();
        if (Boolean.TRUE.equals(request.getAttribute(CorporateAuditScope.FAILURE_RECORDED))) return;
        MutationRoutes.Route route = MutationRoutes.route(request);
        if (route == null) return;
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        AuditContext context = authentication != null && authentication.getPrincipal() instanceof AccessIdentity identity
                ? CorporateAuditScope.identity(identity) : AuditContext.anonymous(route.channel());
        try {
            audit.failure(context, route.change().auditAction(), route.change().auditOperation(), null, null, code, status < 500);
            request.setAttribute(CorporateAuditScope.FAILURE_RECORDED, true);
        } catch (RuntimeException failure) { LOG.error("Corporate refusal audit unavailable: {}", failure.getClass().getSimpleName()); }
    }
}

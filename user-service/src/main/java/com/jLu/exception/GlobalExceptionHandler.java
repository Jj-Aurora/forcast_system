package com.jLu.exception;

// Implements: [REQ-01][AC-02] tasks.md T004 — plan.md#3.6 状态码与异常响应、plan.md#4.1 防御性策略（Fail-Fast）
// 状态码矩阵逐项映射：400/401/403/404/409/422/413/415/502/503/500；
// 错误响应携带同一 X-Request-Id，不暴露堆栈、密钥或内部地址（plan.md#3.6）。
import com.jLu.dto.ApiError;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.BindException;
import org.springframework.validation.FieldError;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.servlet.NoHandlerFoundException;

import javax.servlet.http.HttpServletRequest;
import java.util.UUID;

@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);
    private static final String REQUEST_ID_HEADER = "X-Request-Id";
    private static final String REQUEST_ID_MDC_KEY = "requestId";
    private static final String INTERNAL_ERROR_MESSAGE = "服务器内部错误";

    private final String serviceName;

    public GlobalExceptionHandler(@Value("${spring.application.name}") String serviceName) {
        this.serviceName = serviceName;
    }

    // ---------- 400：参数格式错误（plan.md#3.6） ----------

    @ExceptionHandler(BindException.class)
    public ResponseEntity<ApiError> handleBindException(BindException ex, HttpServletRequest request) {
        ApiError body = base("INVALID_ARGUMENT", "请求参数格式错误", request);
        for (FieldError fieldError : ex.getBindingResult().getFieldErrors()) {
            body.addDetail(fieldError.getField(), fieldError.getDefaultMessage());
        }
        return respond(HttpStatus.BAD_REQUEST, body, ex);
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiError> handleMethodArgumentNotValid(MethodArgumentNotValidException ex,
                                                                 HttpServletRequest request) {
        return handleBindException(ex, request);
    }

    @ExceptionHandler(MissingServletRequestParameterException.class)
    public ResponseEntity<ApiError> handleMissingParam(MissingServletRequestParameterException ex,
                                                       HttpServletRequest request) {
        ApiError body = base("INVALID_ARGUMENT", "请求参数格式错误", request)
                .addDetail(ex.getParameterName(), "缺少必填参数");
        return respond(HttpStatus.BAD_REQUEST, body, ex);
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<ApiError> handleTypeMismatch(MethodArgumentTypeMismatchException ex,
                                                       HttpServletRequest request) {
        ApiError body = base("INVALID_ARGUMENT", "请求参数格式错误", request)
                .addDetail(ex.getName(), "参数类型不正确");
        return respond(HttpStatus.BAD_REQUEST, body, ex);
    }

    @ExceptionHandler(org.springframework.http.converter.HttpMessageNotReadableException.class)
    public ResponseEntity<ApiError> handleUnreadableBody(
            org.springframework.http.converter.HttpMessageNotReadableException ex, HttpServletRequest request) {
        ApiError body = base("INVALID_ARGUMENT", "请求参数格式错误", request)
                .addDetail(null, "请求体无法解析");
        return respond(HttpStatus.BAD_REQUEST, body, ex);
    }

    // ---------- 401 / 403 / 404 / 409（plan.md#3.6） ----------

    @ExceptionHandler(UnauthenticatedException.class)
    public ResponseEntity<ApiError> handleUnauthenticated(UnauthenticatedException ex, HttpServletRequest request) {
        ApiError body = base("UNAUTHENTICATED", ex.getMessage(), request);
        return respond(HttpStatus.UNAUTHORIZED, body, ex);
    }

    @ExceptionHandler(ForbiddenOperationException.class)
    public ResponseEntity<ApiError> handleForbidden(ForbiddenOperationException ex, HttpServletRequest request) {
        ApiError body = base("FORBIDDEN", ex.getMessage(), request);
        return respond(HttpStatus.FORBIDDEN, body, ex);
    }

    @ExceptionHandler({ResourceNotFoundException.class, NoHandlerFoundException.class})
    public ResponseEntity<ApiError> handleNotFound(Exception ex, HttpServletRequest request) {
        String message = ex instanceof ResourceNotFoundException ? ex.getMessage() : "对象不存在或不可见";
        ApiError body = base("NOT_FOUND", message, request);
        return respond(HttpStatus.NOT_FOUND, body, ex);
    }

    @ExceptionHandler(StateConflictException.class)
    public ResponseEntity<ApiError> handleStateConflict(StateConflictException ex, HttpServletRequest request) {
        ApiError body = base("CONFLICT", ex.getMessage(), request);
        return respond(HttpStatus.CONFLICT, body, ex);
    }

    // ---------- 422：业务字段/内容校验失败（plan.md#3.6） ----------

    @ExceptionHandler(BusinessValidationException.class)
    public ResponseEntity<ApiError> handleBusinessValidation(BusinessValidationException ex,
                                                             HttpServletRequest request) {
        ApiError body = base("UNPROCESSABLE", ex.getMessage(), request);
        for (BusinessValidationException.Detail detail : ex.getDetails()) {
            body.addDetail(detail.getField(), detail.getReason());
        }
        return respond(HttpStatus.UNPROCESSABLE_ENTITY, body, ex);
    }

    // ---------- 413 / 415：文件超限、类型不支持（plan.md#3.6） ----------

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<ApiError> handlePayloadTooLarge(MaxUploadSizeExceededException ex,
                                                          HttpServletRequest request) {
        ApiError body = base("PAYLOAD_TOO_LARGE", "文件超过大小限制", request);
        return respond(HttpStatus.PAYLOAD_TOO_LARGE, body, ex);
    }

    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    public ResponseEntity<ApiError> handleUnsupportedMediaType(HttpMediaTypeNotSupportedException ex,
                                                               HttpServletRequest request) {
        ApiError body = base("UNSUPPORTED_MEDIA_TYPE", "不支持的请求内容类型", request);
        return respond(HttpStatus.UNSUPPORTED_MEDIA_TYPE, body, ex);
    }

    // ---------- 502 / 503：上游失败、下游不可用（plan.md#3.6、plan.md#1.6） ----------

    @ExceptionHandler(DownstreamServiceException.class)
    public ResponseEntity<ApiError> handleDownstreamFailure(DownstreamServiceException ex,
                                                            HttpServletRequest request) {
        ApiError body = base("BAD_GATEWAY", ex.getMessage(), request)
                .addDetail(null, "下游服务 " + ex.getDownstreamService() + " 调用失败");
        return respond(HttpStatus.BAD_GATEWAY, body, ex);
    }

    @ExceptionHandler(RemoteServiceUnavailableException.class)
    public ResponseEntity<ApiError> handleServiceUnavailable(RemoteServiceUnavailableException ex,
                                                             HttpServletRequest request) {
        ApiError body = base("SERVICE_UNAVAILABLE", ex.getMessage(), request)
                .addDetail(null, "下游服务 " + ex.getDownstreamService() + " 不可用");
        return respond(HttpStatus.SERVICE_UNAVAILABLE, body, ex);
    }

    // ---------- 500：本地故障，响应不暴露堆栈/密钥/内部地址（plan.md#3.6） ----------

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiError> handleUnexpected(Exception ex, HttpServletRequest request) {
        ApiError body = base("INTERNAL_ERROR", INTERNAL_ERROR_MESSAGE, request);
        log.error("未处理异常 service={} requestId={} path={}", serviceName, body.getRequestId(),
                request.getRequestURI(), ex);
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .header(REQUEST_ID_HEADER, body.getRequestId())
                .body(body);
    }

    private ApiError base(String code, String message, HttpServletRequest request) {
        return new ApiError(code, message, resolveRequestId(request), serviceName);
    }

    private ResponseEntity<ApiError> respond(HttpStatus status, ApiError body, Exception ex) {
        log.warn("请求被拒绝 status={} code={} requestId={} reason={}",
                status.value(), body.getCode(), body.getRequestId(), ex.toString());
        return ResponseEntity.status(status)
                .header(REQUEST_ID_HEADER, body.getRequestId())
                .body(body);
    }

    /** 请求 ID 优先取 MDC（T006 过滤器写入），其次透传请求头，均缺失时生成可追踪 ID（plan.md#4.3）。 */
    private static String resolveRequestId(HttpServletRequest request) {
        String fromMdc = MDC.get(REQUEST_ID_MDC_KEY);
        if (fromMdc != null && !fromMdc.trim().isEmpty()) {
            return fromMdc.trim();
        }
        String fromHeader = request.getHeader(REQUEST_ID_HEADER);
        if (fromHeader != null && !fromHeader.trim().isEmpty()) {
            return fromHeader.trim();
        }
        return UUID.randomUUID().toString();
    }
}

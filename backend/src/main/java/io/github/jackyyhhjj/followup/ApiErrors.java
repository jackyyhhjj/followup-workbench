package io.github.jackyyhhjj.followup;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.server.ResponseStatusException;

@RestControllerAdvice
class ApiErrors {
    private static final Logger LOG = LoggerFactory.getLogger(ApiErrors.class);

    record ErrorBody(String message) {}

    @ExceptionHandler(ResponseStatusException.class)
    ResponseEntity<ErrorBody> business(ResponseStatusException exception) {
        return ResponseEntity.status(exception.getStatusCode()).body(new ErrorBody(exception.getReason()));
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    ResponseEntity<ErrorBody> invalid(MethodArgumentNotValidException exception) {
        var field = exception.getBindingResult().getFieldError();
        return ResponseEntity.badRequest().body(new ErrorBody(
                field == null ? "请检查填写内容。" : field.getDefaultMessage()));
    }

    @ExceptionHandler({HttpMessageNotReadableException.class, MethodArgumentTypeMismatchException.class})
    ResponseEntity<ErrorBody> malformed() {
        return ResponseEntity.badRequest().body(new ErrorBody("请求格式有误，请检查日期、编号和填写内容。"));
    }

    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    ResponseEntity<ErrorBody> unsupportedMediaType() {
        return ResponseEntity.status(HttpStatus.UNSUPPORTED_MEDIA_TYPE).body(new ErrorBody("请使用 JSON 提交。"));
    }

    @ExceptionHandler(DataAccessException.class)
    ResponseEntity<ErrorBody> storageFailure(DataAccessException exception) {
        LOG.error("database_failure request_id={} type={}",
                MDC.get("requestId"), exception.getClass().getSimpleName());
        return ResponseEntity.internalServerError().body(new ErrorBody("系统暂时无法完成操作，请稍后再试。"));
    }
}

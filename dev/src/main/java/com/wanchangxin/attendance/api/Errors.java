package com.wanchangxin.attendance.api;

import static com.wanchangxin.attendance.domain.shared.Check.*;

import com.fasterxml.jackson.databind.*;
import com.wanchangxin.attendance.domain.shared.*;
import java.time.*;
import java.util.*;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.stereotype.*;
import org.springframework.web.bind.ServletRequestBindingException;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

@RestControllerAdvice
class Errors {
  private final ResourceBundle messages = ResourceBundle.getBundle("messages", Locale.ROOT);

  @ExceptionHandler(Problem.class)
  ResponseEntity<?> handle(Problem e) {
    String k = String.valueOf(e.code);
    if (e.code == 4003 && "LOW_SCORE".equals(e.data.get("reason"))) k += ".lowScore";
    return ResponseEntity.status(e.status)
        .body(
            Map.of(
                "code",
                e.code,
                "message",
                messages.containsKey(k) ? messages.getString(k) : "请求无法完成",
                "data",
                e.data));
  }

  @ExceptionHandler({
    IllegalArgumentException.class,
    DateTimeException.class,
    HttpMessageNotReadableException.class,
    ServletRequestBindingException.class,
    MethodArgumentTypeMismatchException.class,
    ClassCastException.class
  })
  ResponseEntity<?> bad() {
    return handle(new Problem(400, 9001, Map.of()));
  }

  @ExceptionHandler(DuplicateKeyException.class)
  ResponseEntity<?> duplicate() {
    return handle(new Problem(409, 9002, Map.of()));
  }
}

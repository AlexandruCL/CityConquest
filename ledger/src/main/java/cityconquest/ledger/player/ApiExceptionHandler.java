package cityconquest.ledger.player;

import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/** Turns ResponseStatusException, validation and malformed-body errors into application/problem+json. */
@RestControllerAdvice
class ApiExceptionHandler extends ResponseEntityExceptionHandler {
}

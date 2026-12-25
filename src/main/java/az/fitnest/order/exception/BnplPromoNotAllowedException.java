package az.fitnest.order.exception;

import lombok.Getter;
import org.springframework.http.HttpStatus;

@Getter
public class BnplPromoNotAllowedException extends BaseException {

    public BnplPromoNotAllowedException(String message) {
        super(message, "BNPL_PROMO_NOT_ALLOWED", HttpStatus.BAD_REQUEST);
    }
}
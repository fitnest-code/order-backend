package az.fitnest.order.exception;

import lombok.Getter;
import org.springframework.http.HttpStatus;

@Getter
public class BnplPromoNotSupportedException extends BaseException {

    public BnplPromoNotSupportedException(String message) {
        super(message, "BNPL_PROMO_NOT_SUPPORTED", HttpStatus.BAD_REQUEST);
    }
}
package az.fitnest.order.model.entity;

import jakarta.persistence.Embeddable;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;

@Embeddable
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@EqualsAndHashCode
public class PlanBenefit {
    private String description;

    /** Admin-chosen icon: a key ("dumbbell") or an uploaded one ("/api/v1/media/stream/123"); null lets the apps pick from the text. */
    @jakarta.persistence.Column(length = 40)
    private String icon;

    public PlanBenefit(String description) {
        this.description = description;
    }
}

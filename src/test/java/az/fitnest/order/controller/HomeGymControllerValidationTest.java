package az.fitnest.order.controller;

import az.fitnest.order.exception.GlobalExceptionHandler;
import az.fitnest.order.service.homegym.HomeGymRulesService;
import az.fitnest.order.service.homegym.HomeGymService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.support.StaticMessageSource;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** A home-gym change without gymId or source is rejected before the service runs. */
@ExtendWith(MockitoExtension.class)
class HomeGymControllerValidationTest {

    @Mock HomeGymService homeGymService;
    @Mock HomeGymRulesService homeGymRulesService;
    MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.standaloneSetup(new HomeGymController(homeGymService, homeGymRulesService))
                .setControllerAdvice(new GlobalExceptionHandler(new StaticMessageSource()))
                .build();
    }

    @Test
    void adminChangeWithoutGymIdIs400() throws Exception {
        mockMvc.perform(put("/api/v1/admin/subscriptions/5/home-gym")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"source\":\"ADMIN\"}"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(homeGymService);
    }

    @Test
    void customerChangeWithoutSourceIs400() throws Exception {
        mockMvc.perform(put("/api/v1/subscriptions/5/home-gym")
                        .header("Idempotency-Key", "k1")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"gymId\":7}"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(homeGymService);
    }
}

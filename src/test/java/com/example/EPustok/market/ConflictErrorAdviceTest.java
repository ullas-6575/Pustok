package com.example.EPustok.market;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.EPustok.ConflictErrorAdvice;
import org.junit.jupiter.api.Test;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Controller;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;

/** An uncaught constraint or lock failure in a marketplace controller is a 409, not a 500. */
class ConflictErrorAdviceTest {

    @Controller
    static class Failing {
        @GetMapping("/constraint")
        public String constraint() {
            throw new DataIntegrityViolationException("internal detail");
        }

        @GetMapping("/lock")
        public String lock() {
            throw new CannotAcquireLockException("internal detail");
        }
    }

    @Test void lostDataRacesAreConflicts() throws Exception {
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new Failing()).setControllerAdvice(new ConflictErrorAdvice()).build();
        mvc.perform(get("/constraint")).andExpect(status().isConflict());
        mvc.perform(get("/lock")).andExpect(status().isConflict());
    }
}

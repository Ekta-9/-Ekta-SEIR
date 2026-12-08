package com.seir.controller;

import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.seir.dto.RepositoryRequest;
import com.seir.dto.RepositoryResponse;
import com.seir.exception.DuplicateResourceException;
import com.seir.service.RepositoryService;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(RepositoryController.class)
class RepositoryControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private RepositoryService repositoryService;

    @Test
    void createRepositoryReturnsCreatedRepository() throws Exception {
        when(repositoryService.registerRepository(any(RepositoryRequest.class)))
                .thenReturn(new RepositoryResponse(1L, "https://github.com/example/payment-system", Instant.parse("2026-01-01T00:00:00Z")));

        mockMvc.perform(post("/api/repositories")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "url": "https://github.com/example/payment-system"
                                }
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id", is(1)))
                .andExpect(jsonPath("$.url", is("https://github.com/example/payment-system")))
                .andExpect(jsonPath("$.createdAt", is("2026-01-01T00:00:00Z")));
    }

    @Test
    void createRepositoryRejectsInvalidRequest() throws Exception {
        mockMvc.perform(post("/api/repositories")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "url": ""
                                }
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message", is("Validation failed")));
    }

    @Test
    void createRepositoryReturnsConflictOnDuplicate() throws Exception {
        when(repositoryService.registerRepository(any(RepositoryRequest.class)))
                .thenThrow(new DuplicateResourceException("Repository already registered"));

        mockMvc.perform(post("/api/repositories")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "url": "https://github.com/example/payment-system"
                                }
                                """))
                .andExpect(status().isConflict());
    }

    @Test
    void listAndDeleteRepositoriesWork() throws Exception {
        when(repositoryService.listRepositories()).thenReturn(List.of(
                new RepositoryResponse(1L, "https://github.com/example/payment-system", Instant.parse("2026-01-01T00:00:00Z"))
        ));
        doNothing().when(repositoryService).deleteRepository("1");

        mockMvc.perform(get("/api/repositories"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)));

        mockMvc.perform(delete("/api/repositories/1"))
                .andExpect(status().isNoContent());
    }
}

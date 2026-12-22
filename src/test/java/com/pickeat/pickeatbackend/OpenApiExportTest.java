package com.pickeat.pickeatbackend;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("local")
class OpenApiExportTest {

    @Autowired
    private MockMvc mockMvc;

    @Test
    @DisplayName("API 호환성 비교에 사용할 OpenAPI 명세를 저장한다")
    void exportsOpenApiSpec() throws Exception {
        byte[] spec = mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.openapi").isString())
                .andExpect(jsonPath("$.paths").isNotEmpty())
                .andReturn().getResponse().getContentAsByteArray();

        Path output = Path.of("build", "openapi.json");
        Files.createDirectories(output.getParent());
        Files.write(output, spec);
    }
}

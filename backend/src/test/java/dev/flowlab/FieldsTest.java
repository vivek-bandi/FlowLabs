package dev.flowlab;

import dev.flowlab.api.Contract;
import dev.flowlab.api.Problem;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import static org.junit.jupiter.api.Assertions.*;

class FieldsTest {
    @Test void rawJsonMatchesBrowserContract() throws Exception {
        var contract=new Contract();
        var samples=Contract.JSON.readTree(Path.of("../docs/fixtures/json-fields.json").toFile());
        for(var sample:samples){
            var request=new MockHttpServletRequest();
            var raw=sample.get("raw").asText();
            request.setContent(raw.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            if(sample.has("value")){
                var actual=contract.read(request);
                contract.require("Fields",actual);
                assertEquals(sample.get("value").toString(),actual.toString(),raw);
            } else {
                assertThrows(Problem.class,()->contract.require("Fields",contract.read(request)),raw);
            }
        }
    }
}

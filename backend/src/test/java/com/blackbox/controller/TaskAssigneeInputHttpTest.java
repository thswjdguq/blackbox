package com.blackbox.controller;

import com.blackbox.exception.GlobalExceptionHandler;
import com.blackbox.service.TaskService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import java.util.UUID;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** JSON/Bean Validation 검사. 실제 저장·권한은 별도의 JWT/DB 검사가 맡는다. */
class TaskAssigneeInputHttpTest {
    final TaskService service=mock(TaskService.class);
    final String path="/api/projects/"+UUID.randomUUID()+"/tasks";
    MockMvc mvc;
    @BeforeEach void setup(){mvc=MockMvcBuilders.standaloneSetup(new TaskController(service)).setControllerAdvice(new GlobalExceptionHandler())
            .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver()).build();}

    @Test void createRejectsNullElementsBeforeInvokingTheService() throws Exception {
        for(String ids:new String[]{"[null]","[\""+UUID.randomUUID()+"\",null]","[null,null]"})
            mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content("{\"title\":\"합성 업무\",\"assigneeIds\":"+ids+"}"))
                    .andExpect(status().isBadRequest());
        verifyNoInteractions(service);
    }
    @Test void assignRejectsMissingNullListAndNullElementBeforeTheService() throws Exception {
        for(String json:new String[]{"{}","{\"assigneeIds\":null}","{\"assigneeIds\":[null]}"})
            mvc.perform(put(path+"/"+UUID.randomUUID()+"/assignees").contentType(MediaType.APPLICATION_JSON).content(json))
                    .andExpect(status().isBadRequest());
        verifyNoInteractions(service);
    }
    @Test void optionalCreateAndEmptyAssignmentRemainValid() throws Exception {
        for(String extra:new String[]{"",",\"assigneeIds\":null",",\"assigneeIds\":[]"})
            mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content("{\"title\":\"합성 업무\""+extra+"}"))
                    .andExpect(status().isCreated());
        mvc.perform(put(path+"/"+UUID.randomUUID()+"/assignees").contentType(MediaType.APPLICATION_JSON).content("{\"assigneeIds\":[]}"))
                .andExpect(status().isOk());
        verify(service,times(3)).createTask(any(),any(),isNull());verify(service).setAssignees(any(),any(),any(),isNull());
    }
}

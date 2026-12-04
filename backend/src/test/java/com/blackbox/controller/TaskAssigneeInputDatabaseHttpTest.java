package com.blackbox.controller;

import com.blackbox.entity.*;
import com.blackbox.scheduler.ScoreScheduler;
import com.blackbox.security.JwtService;
import com.blackbox.service.EmailNotificationTransport;
import com.blackbox.service.TaskService;
import com.blackbox.dto.CreateTaskRequest;
import com.blackbox.dto.AssignTaskRequest;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import java.util.Arrays;
import java.util.UUID;
import static com.blackbox.repository.ReviewFixtures.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** 실제 JWT·검증·업무/담당자 저장. 외부 전송은 끈 전용 검사 환경만 사용한다. */
@SpringBootTest(properties={"app.mail.enabled=false","app.task-reminders.enabled=false","spring.datasource.hikari.minimum-idle=0","spring.datasource.hikari.maximum-pool-size=4"})
@AutoConfigureMockMvc @ActiveProfiles("test")
class TaskAssigneeInputDatabaseHttpTest {
    @Autowired MockMvc mvc;
    @Autowired JwtService jwt;
    @Autowired EntityManager em;
    @Autowired PlatformTransactionManager transactions;
    @Autowired JdbcTemplate jdbc;
    @Autowired TaskService taskService;
    @MockitoBean ScoreScheduler scheduler;
    @MockitoBean EmailNotificationTransport smtp;
    User leader,worker;UUID projectId,taskId;
    @BeforeEach void setup(){new TransactionTemplate(transactions).executeWithoutResult(s->{
        leader=user(em,"합성 입력 검사 팀장");worker=user(em,"합성 입력 검사 담당자");
        var p=project(em,leader);member(em,p,leader,"LEADER");member(em,p,worker,"MEMBER");
        var task=new Task();task.setProject(p);task.setCreatedBy(leader);task.setTitle("기존 합성 업무");task.setStatus("TODO");task.setPriority("MEDIUM");em.persist(task);
        var a=new TaskAssignee();a.setTask(task);a.setUser(worker);em.persist(a);em.flush();projectId=p.getId();taskId=task.getId();
    });}
    String path(){return "/api/projects/"+projectId+"/tasks";}
    String token(){return "Bearer "+jwt.generateAccessToken(leader.getEmail());}
    long tasks(){return jdbc.queryForObject("SELECT count(*) FROM tasks WHERE project_id=?",Long.class,projectId);}
    long assigned(){return jdbc.queryForObject("SELECT count(*) FROM task_assignees WHERE task_id=? AND user_id=?",Long.class,taskId,worker.getId());}

    @Test void invalidCreationReturns400AndLeavesNoTaskOrNotification() throws Exception {
        mvc.perform(post(path()).header("Authorization",token()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"title\":\"잘못된 합성 업무\",\"assigneeIds\":[\""+worker.getId()+"\",null]}"))
                .andExpect(status().isBadRequest());
        assertEquals(1,tasks());assertEquals(1,assigned());
        assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM user_notifications WHERE project_id=?",Long.class,projectId));
    }
    @Test void invalidReassignmentPreservesTheExistingAssignee() throws Exception {
        mvc.perform(put(path()+"/"+taskId+"/assignees").header("Authorization",token()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"assigneeIds\":[null,\""+leader.getId()+"\"]}"))
                .andExpect(status().isBadRequest());
        assertEquals(1,assigned());assertEquals(1,tasks());
    }
    @Test void validIdsAndExplicitClearStillWork() throws Exception {
        mvc.perform(post(path()).header("Authorization",token()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"title\":\"정상 합성 업무\",\"assigneeIds\":[\""+worker.getId()+"\"]}"))
                .andExpect(status().isCreated());assertEquals(2,tasks());
        mvc.perform(put(path()+"/"+taskId+"/assignees").header("Authorization",token()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"assigneeIds\":[]}"))
                .andExpect(status().isOk());assertEquals(0,assigned());
    }
    @Test void internalCallsAlsoReturn400AndRollbackWithoutClearingAssignees(){
        var ids=Arrays.asList(worker.getId(),null);
        var create=assertThrows(ResponseStatusException.class,()->taskService.createTask(projectId,
                new CreateTaskRequest("잘못된 내부 합성 업무",null,null,null,null,ids,null,null,null,null),leader));
        assertEquals(400,create.getStatusCode().value());assertEquals(1,tasks());
        var assign=assertThrows(ResponseStatusException.class,()->taskService.setAssignees(projectId,taskId,new AssignTaskRequest(ids),leader));
        assertEquals(400,assign.getStatusCode().value());assertEquals(1,assigned());
    }
}

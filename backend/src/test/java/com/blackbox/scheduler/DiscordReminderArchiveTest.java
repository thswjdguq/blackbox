package com.blackbox.scheduler;

import com.blackbox.entity.Meeting;
import com.blackbox.entity.Project;
import com.blackbox.repository.MeetingRepository;
import com.blackbox.service.DiscordNotificationService;
import org.junit.jupiter.api.Test;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class DiscordReminderArchiveTest {
    final MeetingRepository meetings = mock(MeetingRepository.class);
    final DiscordNotificationService discord = mock(DiscordNotificationService.class);
    final DiscordReminderScheduler scheduler = new DiscordReminderScheduler(meetings, discord, "http://localhost:3000");

    @Test void archivedMeetingsAreNeitherSentNorMarkedWhileActiveOnesContinue() {
        Meeting archived = meeting(true), active = meeting(false);
        when(meetings.findUpcomingUnnotified(any(), any())).thenReturn(List.of(archived, active));
        scheduler.sendMeetingReminders();
        verify(discord).notifyMeetingReminder(active, active.getProject(), "http://localhost:3000");
        verifyNoMoreInteractions(discord);
        verify(meetings, never()).save(archived);
        verify(meetings).save(active);
        assertFalse(archived.isDiscordNotified());
        assertTrue(active.isDiscordNotified());
    }

    @Test void unarchivingLeavesTheUnnotifiedMeetingAvailableForTheNextRun() {
        Meeting archived = meeting(true);
        when(meetings.findUpcomingUnnotified(any(), any())).thenReturn(List.of(archived));
        scheduler.sendMeetingReminders();
        verifyNoInteractions(discord);
        archived.getProject().setArchivedAt(null);
        scheduler.sendMeetingReminders();
        verify(discord).notifyMeetingReminder(archived, archived.getProject(), "http://localhost:3000");
        assertTrue(archived.isDiscordNotified());
    }

    private Meeting meeting(boolean archived) {
        Project p = new Project(); if (archived) p.setArchivedAt(OffsetDateTime.now());
        Meeting m = new Meeting(); m.setId(UUID.randomUUID()); m.setProject(p); m.setDiscordNotified(false); return m;
    }
}

package com.ticketassistant.domain;

/** Lifecycle enforced by ticket_pkg: NEW -> DRAFTED -> SOLVED (NEW -> SOLVED also allowed). */
public enum TicketStatus { NEW, DRAFTED, SOLVED }

package com.dspro.android.data.notes

/** JDBC harness: production NotesRepository expects Room NotesDatabase; redirect to JdbcNotesHarness. */
internal typealias NotesDatabase = JdbcNotesHarness
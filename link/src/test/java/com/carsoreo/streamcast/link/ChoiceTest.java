package com.carsoreo.streamcast.link;

import org.json.JSONArray;
import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

public class ChoiceTest {

    @Test
    public void whatIsOn() {
        Choice choice = new Choice(Choice.QUALITY, List.of(new Choice.Option(Choice.AUTO, "Auto"), new Choice.Option("a", "720p")), "a");
        assertEquals(1, choice.at());
        assertEquals("720p", choice.nowName());
        assertEquals("", new Choice(Choice.AUDIO, choice.options, "gone").nowName());
        assertNull(Choice.of(List.of(choice), Choice.AUDIO));
    }

    @Test
    public void aTvMaySayAnything() {
        assertEquals(List.of(), Choice.parse(null));
        String[] wrong = {"[1]", "[{}]", "[{\"kind\":\"audio\"}]", "[{\"kind\":\"audio\",\"options\":[1,{\"id\":\"\"},{\"id\":\"a\"}]}]", "[{\"kind\":\"volume\",\"options\":[{\"id\":\"a\"},{\"id\":\"b\"}]}]"};
        for (String json : wrong) assertEquals(json, 0, Choice.parse(new JSONArray(json)).size());
    }
}

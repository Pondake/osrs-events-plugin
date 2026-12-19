package com.osrsevents;

import static org.junit.Assert.assertEquals;
import com.google.gson.Gson;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.Test;

public class RollTest
{
	private final Map<String, String> announced = new HashMap<>();

	private int newRolls(String roll)
	{
		String json = "{\"events\":[{\"id\":\"a\",\"roll\":" + roll + "}]}";
		List<ApiModels.EventInfo> events = new Gson().fromJson(json, ApiModels.EventsResponse.class).events;

		return OsrsEventsPlugin.newRolls(events, announced).size();
	}

	@Test
	public void aTurnIsAnnouncedOnce()
	{
		assertEquals(0, newRolls("null"));
		assertEquals(1, newRolls("{\"turn\":2,\"team\":false,\"allowed\":true}"));
		assertEquals(0, newRolls("{\"turn\":2,\"team\":false,\"allowed\":true}"));
		assertEquals(0, newRolls("null"));
		assertEquals(0, newRolls("{\"turn\":2,\"team\":false,\"allowed\":true}"));
		assertEquals(1, newRolls("{\"turn\":3,\"team\":true,\"allowed\":true}"));
	}

	@Test
	public void aSpentDailyLimitIsSaidOnceAndTheNextDayIsNews()
	{
		assertEquals(1, newRolls("{\"turn\":2,\"team\":false,\"allowed\":false}"));
		assertEquals(0, newRolls("{\"turn\":2,\"team\":false,\"allowed\":false}"));
		assertEquals(1, newRolls("{\"turn\":2,\"team\":false,\"allowed\":true}"));
	}

	@Test
	public void anOlderServerAnnouncesNothing()
	{
		assertEquals(0, OsrsEventsPlugin.newRolls(null, announced).size());
		assertEquals(0, newRolls("null"));
	}
}

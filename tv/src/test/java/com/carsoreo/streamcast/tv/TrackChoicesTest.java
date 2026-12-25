package com.carsoreo.streamcast.tv;

import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.TrackGroup;
import androidx.media3.common.TrackSelectionParameters;
import androidx.media3.common.Tracks;

import com.carsoreo.streamcast.link.Choice;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** What the lines are called, and which there are. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class TrackChoicesTest {

    private final TrackChoices choices = new TrackChoices();

    private static Tracks.Group group(Format... formats) {
        int[] support = new int[formats.length];
        Arrays.fill(support, C.FORMAT_HANDLED);
        return new Tracks.Group(new TrackGroup(formats), true, support, new boolean[formats.length]);
    }

    private static Format.Builder audio(String language) {
        return new Format.Builder().setSampleMimeType(MimeTypes.AUDIO_AAC).setLanguage(language).setChannelCount(2);
    }

    private static Format.Builder video(int width, int height, int bitrate) {
        return new Format.Builder().setSampleMimeType(MimeTypes.VIDEO_H264).setWidth(width).setHeight(height).setPeakBitrate(bitrate);
    }

    private List<String> names(String kind, Tracks.Group... groups) {
        choices.tracks(new Tracks(List.of(groups)));
        Choice choice = Choice.of(choices.list(), kind);
        List<String> names = new ArrayList<>();
        if (choice != null) for (Choice.Option option : choice.options) names.add(option.name);
        return names;
    }

    @Test
    public void sound() {
        assertEquals(List.of(), names(Choice.AUDIO, group(audio("en").build())));
        assertEquals(List.of("English", "Portuguese (Brazil)", "Director"), names(Choice.AUDIO, group(audio("en").build()), group(audio("pt-BR").build()), group(audio("en").setLabel("Director").build())));
        assertEquals(List.of("English  ·  Stereo", "English  ·  5.1"), names(Choice.AUDIO, group(audio("en").build()), group(audio("en").setChannelCount(6).build())));
        assertEquals("nobody knows what they are", List.of("Stereo  ·  1", "Stereo  ·  2"), names(Choice.AUDIO, group(audio(null).setId("1").setRoleFlags(C.ROLE_FLAG_MAIN).build()), group(audio("und").setId("2").build())));
        assertEquals(List.of("English", "English  ·  Audio description"), names(Choice.AUDIO, group(audio("en").build()), group(audio("en").setRoleFlags(C.ROLE_FLAG_DESCRIBES_VIDEO).build())));
    }

    /** What a playlist calls by one name is one group to the player, also in several formats. */
    @Test
    public void oneSoundInStereoAndSurround() {
        Format stereo = audio("en").build(), surround = audio("en").setSampleMimeType(MimeTypes.AUDIO_AC3).setChannelCount(6).build();
        assertEquals(List.of("English", "French"), names(Choice.AUDIO, group(stereo, surround), group(audio("fr").build())));
        assertTrue(choices.choose(Choice.AUDIO, choices.list().get(0).options.get(0).id));
        TrackSelectionParameters now = choices.apply(new TrackSelectionParameters.Builder(RuntimeEnvironment.getApplication()).build());
        assertEquals("only the one with the most channels", List.of(1), now.overrides.values().iterator().next().trackIndices);
    }

    @Test
    public void quality() {
        assertEquals("cinema format, best first", List.of("Auto", "1080p", "720p60", "480p"),
                names(Choice.QUALITY, group(video(640, 480, 1).build(), video(1920, 804, 1).build(), video(1280, 720, 1).setFrameRate(59.94f).build())));
        assertEquals(List.of("Auto", "720p  ·  5.0 Mbit/s", "720p  ·  2.4 Mbit/s", "360p"),
                names(Choice.QUALITY, group(video(1280, 720, 2_400_000).build(), video(640, 360, 700_000).build(), video(1280, 720, 5_000_000).build())));
        assertEquals("sizes that nobody has written down", List.of("Auto", "2.0 Mbit/s", "800 kbit/s"), names(Choice.QUALITY, group(video(-1, -1, 800_000).build(), video(-1, -1, 2_000_000).build())));
        assertEquals(List.of(), names(Choice.QUALITY, group(video(1280, 720, 1).build())));
    }

    @Test
    public void whatTheTvCannotPlayIsNotOffered() {
        Tracks.Group group = new Tracks.Group(new TrackGroup(video(3840, 2160, 3).build(), video(1920, 1080, 2).build(), video(1280, 720, 1).build()), true,
                new int[]{C.FORMAT_EXCEEDS_CAPABILITIES, C.FORMAT_HANDLED, C.FORMAT_HANDLED}, new boolean[3]);
        assertEquals(List.of("Auto", "1080p", "720p"), names(Choice.QUALITY, group));
    }

    @Test
    public void captionsNobodyHasAnnounced() {
        Tracks.Group captions = group(new Format.Builder().setSampleMimeType(MimeTypes.APPLICATION_CEA608).build());
        assertEquals(List.of(), names(Choice.SUBTITLES, captions));
        TrackSelectionParameters before = new TrackSelectionParameters.Builder(RuntimeEnvironment.getApplication()).build();
        assertEquals("read all the same", 1, choices.apply(before).overrides.size());

        assertTrue("words", choices.captions());
        assertFalse("no longer news", choices.captions());
        assertEquals(List.of("Off", "Captions"), names(Choice.SUBTITLES, captions));
        assertEquals("Off", choices.list().get(0).nowName());
        assertTrue(choices.choose(Choice.SUBTITLES, "captions"));
        assertTrue(choices.subtitlesShown());
        assertTrue(choices.choose(Choice.SUBTITLES, Choice.OFF));
        assertFalse(choices.subtitlesShown());
        assertTrue(choices.apply(before).disabledTrackTypes.contains(C.TRACK_TYPE_TEXT));
    }

    @Test
    public void aLinkWithOtherBitrates() {
        names(Choice.QUALITY, group(video(1280, 720, 2_400_000).build(), video(640, 360, 700_000).build()));
        assertTrue(choices.choose(Choice.QUALITY, choices.list().get(0).options.get(2).id));
        names(Choice.QUALITY, group(video(1280, 720, 2_300_000).build(), video(640, 360, 690_000).build()));
        assertEquals("360p", choices.list().get(0).nowName());
        choices.tracks(Tracks.EMPTY);
        assertEquals("between two links", "360p", choices.list().get(0).nowName());
        assertFalse(choices.choose(Choice.QUALITY, "gone"));
    }
}

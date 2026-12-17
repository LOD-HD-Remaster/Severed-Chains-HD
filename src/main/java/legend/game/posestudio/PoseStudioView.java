package legend.game.posestudio;

import javafx.animation.AnimationTimer;
import javafx.animation.PauseTransition;
import javafx.geometry.Insets;
import javafx.geometry.Point2D;
import javafx.geometry.Pos;
import javafx.scene.AmbientLight;
import javafx.scene.DepthTest;
import javafx.scene.Group;
import javafx.scene.Parent;
import javafx.scene.SceneAntialiasing;
import javafx.scene.SubScene;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBase;
import javafx.scene.control.ButtonType;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.Menu;
import javafx.scene.control.MenuBar;
import javafx.scene.control.MenuItem;
import javafx.scene.control.RadioButton;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.SeparatorMenuItem;
import javafx.scene.control.Slider;
import javafx.scene.control.Spinner;
import javafx.scene.control.SpinnerValueFactory;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TextInputControl;
import javafx.scene.control.TextInputDialog;
import javafx.scene.control.ToggleButton;
import javafx.scene.control.ToggleGroup;
import javafx.scene.control.Tooltip;
import javafx.scene.control.TreeItem;
import javafx.scene.control.TreeView;
import javafx.scene.image.Image;
import javafx.scene.input.KeyCode;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Pane;
import javafx.scene.layout.Priority;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;
import javafx.stage.Window;
import javafx.scene.paint.Color;
import javafx.scene.paint.PhongMaterial;
import javafx.scene.shape.CullFace;
import javafx.scene.shape.Cylinder;
import javafx.scene.shape.MeshView;
import javafx.scene.shape.Sphere;
import javafx.scene.shape.TriangleMesh;
import javafx.scene.shape.VertexFormat;
import javafx.scene.transform.Affine;
import javafx.util.Duration;
import org.joml.Matrix3f;
import org.joml.Vector3f;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.Deque;

/**
 * HD Pose Studio: a 3D viewport of a rigged HD character with a skeleton overlay, click-to-select joints, a rotation gizmo (three rings) and per-joint
 * X/Y/Z controls. Standalone JavaFX (no game process); the pose is saved as JSON ({@link StudioPose}).
 * <p>
 * Scene frame: JavaFX is Y-down, so the rig (Y-up, metres) is shown at centimetres rotated 180 degrees about X: (x, y, z) -> (100x, -100y, -100z). That keeps handedness.
 * All interaction maths (rays, ring drags) is done in the rig's own source frame.
 */
public final class PoseStudioView {
  // Apply the TD-55 workaround to this Haschel battle calibration from the first static pose.
  private static final String HASCHEL_BATTLE_CALIBRATION = "35f89f0f2d8287ba3927bbd846e21742d4823dcaab2f48ab3eabc1bf128cc715";
  public static final int WEAPON = -2;
  private static final double S = StudioViewportCamera.SCENE_SCALE;
  private static final float DEG = (float)(Math.PI / 180.0);

  private final StudioRig rig;
  private final boolean blockingTexture;
  private final javafx.beans.property.ReadOnlyStringWrapper documentTitle = new javafx.beans.property.ReadOnlyStringWrapper();
  private final StudioPose pose;
  private final Path saveDir;
  /** The folder given at launch; recovery copies stay there for every character. */
  private final Path launchDir;
  private final StudioWeapon weapon;

  // model
  private final float[] skinPos;
  private final float[] skinNrm;
  private final float[] meshPoints;
  private final TriangleMesh mesh;
  private final boolean explicitNormals;
  private final float[] meshNormals;
  private final MeshView meshView;
  private Matrix3f[] rot;
  private Vector3f[] pos;
  /** Joint positions as drawn, for the skeleton markers only: {@link #pos} except while a held draft is inspected. */
  private Vector3f[] markerPos;

  // scene
  private final SubScene sub;
  private final Pane viewPane = new Pane();
  private final Group modelGroup = new Group();
  private final Group overlay = new Group();
  private final Sphere[] markers;
  private final Cylinder[] bones;
  private final Sphere[] nativeMarkers;
  private final Cylinder[] nativeBones;
  private final Group gizmo = new Group();
  private final MeshView[] rings = new MeshView[3];
  private final PhongMaterial[] ringMaterial = new PhongMaterial[3];
  private final PhongMaterial[] ringHot = new PhongMaterial[3];
  private final Group ikGizmo = new Group();
  private final Cylinder[] ikAxisShafts = new Cylinder[3];
  private final Sphere[] ikAxisTips = new Sphere[3];
  private final Sphere ikTargetSphere = new Sphere(1.0);
  private final PhongMaterial matIkReachable = this.flatTranslucent(Color.web("#4dd96b"), 0.85);
  private final PhongMaterial matIkUnreachable = this.flatTranslucent(Color.web("#ff9933"), 0.90);
  private final PhongMaterial matJoint = this.flat(Color.web("#e8d27a"));
  private final PhongMaterial matFinger = this.flat(Color.web("#9fd0e8"));
  private final PhongMaterial matSelected = this.flat(Color.web("#ff9a2e"));
  private final PhongMaterial matBone = this.flat(Color.web("#b9c0c8"));
  private final PhongMaterial matNativeGhost = this.flat(Color.web("#4da6ff", 0.35));

  private final StudioViewportCamera viewportCamera;
  private final float restMinY;
  private final float unit; // character height in scene cm / 100: sizes of markers and the gizmo scale with it

  // selection and editing
  private int selected = -1;
  private boolean dirty = true;
  private boolean suppress;
  private long lastEditNanos;
  private record EditorSnapshot(StudioPose pose, StudioCorrectionLayer layer, StudioWeaponConstraint constraint, StudioContacts contacts,
                                boolean frameEdited, float playhead, com.google.gson.JsonObject retainedDraft,
                                Basis basis, java.util.BitSet touched, PreviewMode previewMode) { }
  private final Deque<EditorSnapshot> undo = new ArrayDeque<>();
  private final Deque<EditorSnapshot> redo = new ArrayDeque<>();
  /** The undo point of an edit not yet accepted, and the redo steps it displaced, so a refused edit leaves no trace. */
  private EditorSnapshot pendingGesture;
  private java.util.List<EditorSnapshot> pendingRedo = java.util.List.of();

  /**
   * What the preview showed at the playhead before any edit or draft, and the channels where that is a partly blended
   * correction (not editable there). Channels are those of {@link StudioKeyCompose}.
   */
  private record Basis(float playhead, StudioPose shown, java.util.BitSet locked) { }
  private Basis basis;
  /** The channels the user has edited at the playhead since it was last redrawn. */
  private java.util.BitSet touched = new java.util.BitSet();
  private boolean editRefused;

  // ring drag
  private int dragAxis = -1;
  private Vector3f dragNormal;
  private Vector3f dragCenter;
  private Vector3f dragStart;
  private float[] dragEuler;
  private Matrix3f dragParent;
  private boolean dragLinear;
  private double dragStartX;
  private double dragStartY;
  private double dragRadiusPx;
  private Point2D dragTangent;
  private Float frozenShiftY;
  private float lastShiftY;

  // ui
  private final BorderPane root = new BorderPane();
  private final TreeView<Integer> tree = new TreeView<>();
  private final Label jointLabel = new Label("No joint selected");
  private final Label status = new Label("");
  private final Label noticeLabel = new Label("");
  // Phase 9.1: experience modes (display only; nothing here is authoring state)
  private ExperienceMode mode = ExperienceMode.load();
  private final java.util.List<Runnable> modeRules = new java.util.ArrayList<>();
  private final java.util.Map<String, javafx.scene.Node> modeNodes = new java.util.LinkedHashMap<>();
  private final ComboBox<ExperienceMode> modeBox = new ComboBox<>();
  private final ToggleButton btnTimelineMore = new ToggleButton("More timeline options");
  private final ToggleButton btnTimelineBlend = new ToggleButton("Blending");
  private final Label guideLabel = new Label("");
  private final Label ikTargetLabel = new Label("IK Target (cm):");
  private final VBox inspectorBox = new VBox(4);
  private final VBox guideBox = new VBox(4);
  private final Label guideHint = new Label("");
  private final Label guideTitle = new Label("");
  private final Label guideDesc = new Label("");
  private final Label guideSteps = new Label("");
  private final Label guideScope = new Label("");
  private final Label replayNote = new Label("");
  private final Button btnGuideClose = new Button("Close guide");
  private GuidedTask activeTask;
  private final StudioEditorHelp editorHelp;
  private final StudioProjectDialogs projectDialogs;
  private final StudioLiveGamePanel liveGame = new StudioLiveGamePanel(this);
  private final Label ikIntroLabel = new Label("");
  private final Button btnSnapPrimary = new Button("Snap RightHand");
  private final Button btnSnapSecondary = new Button("Snap LeftHand");
  private final Label scopeEffectLabel = new Label("");
  private final javafx.scene.control.ListView<String> partsList = new javafx.scene.control.ListView<>();
  enum InspectorTab { POSE, IK, WEAPON, BATTLE, DISPLAY, LIVE_GAME, IMPORTED, DIAGNOSTICS, PACKAGE }

  private final java.util.Map<InspectorTab, Tab> inspectorTabList = new java.util.EnumMap<>(InspectorTab.class);
  private final java.util.List<Integer> partJoints = new java.util.ArrayList<>();
  private boolean partsSync;
  private final PauseTransition noticeTimer = new PauseTransition(Duration.seconds(7));
  private volatile boolean disposed;
  private final AnimationTimer frameTimer = new AnimationTimer() {
    @Override
    public void handle(final long now) {
      PoseStudioView.this.tickPlayback(now);
      PoseStudioView.this.flush();
      PoseStudioView.this.pollGameStatus(now);
    }
  };
  private long lastGameStatusCheck;
  /** Status messages of this window, newest first, so a long or replaced one can still be read. */
  private final java.util.ArrayDeque<String> recentMessages = new java.util.ArrayDeque<>();
  private final java.util.Set<javafx.scene.control.Dialog<?>> importDialogs = new java.util.HashSet<>();
  private final Slider[] sliders = new Slider[3];
  private final Spinner<Double>[] spinners = new Spinner[3];
  private final Label[] axisLabels = new Label[3];
  private final Slider[] moveSliders = new Slider[3];
  private final Spinner<Double>[] moveSpinners = new Spinner[3];
  private final CheckBox groundBox = new CheckBox("Keep the lowest point on the floor (Up / down is automatic)");
  private final CheckBox mirror = new CheckBox("Mirror to the opposite side");
  private final CheckBox limits = new CheckBox("Anatomical limits");
  private final CheckBox showSkeleton = new CheckBox("Skeleton");
  private final CheckBox showFingers = new CheckBox("Fingers");
  private final CheckBox showModel = new CheckBox("Model");
  private final CheckBox showWeapon = new CheckBox("Weapon");
  private final Label moveSectionLabel = new Label("Pelvis position (cm)");
  private final RadioButton localAxes = new RadioButton("Bone axes");
  private final RadioButton worldAxes = new RadioButton("World axes");
  private final StudioIK ik;
  // Phase 10: environmental contacts (editor only)
  private final StudioContacts contacts = new StudioContacts();
  private boolean contactBusy;
  private boolean contactAction;
  private final StudioContactPanel contactPanel = new StudioContactPanel(this);
  private final javafx.scene.shape.Box contactPlane = new javafx.scene.shape.Box(260, 0.4, 260);
  private final Sphere[] contactMarkers = new Sphere[StudioIK.Limb.values().length];
  private final PhongMaterial matContactHeld = this.flatTranslucent(Color.web("#2d9cdb"), 0.90);
  private boolean ikMode;
  private StudioIK.Limb activeIkLimb;
  private final Vector3f ikTargetWorld = new Vector3f();
  private final Vector3f ikBasePoleDir = new Vector3f(0, 0, -1);
  private final Vector3f ikPoleDir = new Vector3f(0, 0, -1);
  private float ikPoleRollDeg;
  private final Matrix3f ikMaintainRot = new Matrix3f();
  private final StudioIK.SolveResult ikResult = new StudioIK.SolveResult();
  private int ikDragAxis = -1;
  private Vector3f ikDragAxisVec;
  private Vector3f ikDragNormal;
  private Vector3f ikDragStartHit;
  private Vector3f ikDragStartTarget;
  private final ToggleButton btnModeFk = new ToggleButton("FK — Rotate joints");
  private final ToggleButton btnModeIk = new ToggleButton("IK — Move hands and feet");
  private final ComboBox<StudioIK.Limb> ikLimbBox = new ComboBox<>();
  @SuppressWarnings("unchecked")
  private final Spinner<Double>[] ikTargetSpinners = new Spinner[3];
  private final CheckBox ikMaintainOrientBox = new CheckBox("Maintain Orientation");
  private final Slider ikPoleSlider = new Slider(-180, 180, 0);
  private final Label ikInfoLabel = new Label("Select a hand or foot");
  private final Label ikReachLabel = new Label("");
  private final VBox ikPanel = new VBox(5);
  private final StudioWeaponConstraint weaponConstraint = new StudioWeaponConstraint();
  private final Sphere primaryGripMarker = new Sphere(1.0);
  private final Sphere secondaryGripMarker = new Sphere(1.0);
  private int selectedGripIndex = -1;
  private final ComboBox<StudioWeaponConstraint.Mode> weaponConstraintModeBox = new ComboBox<>();
  private final ComboBox<StudioIK.Limb> primaryHandBox = new ComboBox<>();
  private final ComboBox<StudioIK.Limb> secondaryHandBox = new ComboBox<>();
  private final CheckBox lockPrimaryBox = new CheckBox("Lock");
  private final CheckBox lockSecondaryBox = new CheckBox("Lock");
  private final CheckBox orientPrimaryBox = new CheckBox("Keep Orient");
  private final CheckBox orientSecondaryBox = new CheckBox("Keep Orient");
  private final Label primaryErrLabel = new Label("Primary: not captured");
  private final Label secondaryErrLabel = new Label("Secondary: not captured");
  private final Button btnBakeGrips = new Button("Bake Grips...");
  private final StudioWindowLayout windowLayout = new StudioWindowLayout();
  private final TabPane inspectorTabs = new TabPane();
  private MenuBar menuBar;
  private final PauseTransition autosave = new PauseTransition(Duration.millis(500));
  private final Path workingFile;
  /** True after the user chose Discard for a pose with no animation open. */
  private boolean discardedPose;
  private final Path savedFile;
  private final Path animWorkingFile;
  private final Path animSavedFile;

  // timeline / playback & non-destructive correction layer (M2/M3)
  public enum PreviewMode { NATIVE, CORRECTED, BLENDED }

  private StudioClip clip;
  private final StudioPose nativeSamplePose;
  private final StudioCorrectionLayer correctionLayer = new StudioCorrectionLayer();
  private StudioCorrectionLayer.CorrectiveKeyframe clipboardKeyframe;
  private StudioCorrectionLayer.CorrectiveKeyframe draggingKeyframe;
  // Phase 9: multi-key selection (key positions, so it survives undo copies), clipboard, group drag, project file
  private final java.util.TreeSet<Float> selectedKeys = new java.util.TreeSet<>();
  private Float selectionAnchor;
  private StudioKeyOps.Clipboard keyClipboard;
  private java.util.List<Float> dragStartPositions;
  private float dragGrabKey;
  private boolean dragUndoPushed;
  private EditorSnapshot dragSnapshot;
  private Path currentProjectFile;
  private String projectFileRevision;
  private String savedPoseRevision;
  private String workingPoseRevision;
  private String savedClipRevision;
  private final DocumentTransition<AuthoringState> document = new DocumentTransition<>();
  private Path recoveryFile;
  private String recoveryRevision = "";
  private AuthoringState recoveredState;
  private String recoveryOriginal = "";
  private BaselineRefs projectBaselineRefs;

  private record AuthoringState(boolean production, String baselineRevision, com.google.gson.JsonObject content) { }
  private final Label selectionLabel = new Label("");
  private final Button btnImportPose = new Button("Import Pose...");
  private final Button btnMoveKeys = new Button("Move...");
  private final Button btnAdjust = new Button("Adjust...");
  private float playheadKeyPos;
  private boolean playing;
  private boolean samplingClip;
  private boolean unsavedFrameEdits;
  private com.google.gson.JsonObject retainedDraft;
  /** The pose as last shown or recorded: a redraw request that leaves it unchanged is not an edit. */
  private StudioPose shownPose;
  private boolean syncingBlendControls;
  private PreviewMode previewMode = PreviewMode.BLENDED;
  private long lastPlaybackNanos;
  private double playbackSpeed = 1.0;

  private final Button btnFirst = new Button("|< Stop");
  private final Button btnPrevKey = new Button("<K");
  private final Button btnPrevFrame = new Button("<F");
  private final Button btnPlay = new Button("Play");
  private final Button btnNextFrame = new Button("F>");
  private final Button btnNextKey = new Button("K>");
  private final Button btnLast = new Button(">|");
  private final CheckBox loopBox = new CheckBox("Loop");
  private final ComboBox<String> speedBox = new ComboBox<>();
  private final Spinner<Integer> rangeStartSpin = new Spinner<>(0, 0, 0);
  private final Spinner<Integer> rangeEndSpin = new Spinner<>(0, 0, 0);
  private final Label timeLabel = new Label("Static pose (no animation loaded)");
  private final Label provenanceLabel = new Label("");
  private final Label unsavedLabel = new Label("");
  private final Button btnReturnToDraft = new Button("Return to draft");
  private final Button btnDiscardDraft = new Button("Discard draft");
  private final FlowPane draftBar = new FlowPane(6, 4);
  private boolean handlingRetainedDraftConflict;
  enum DraftConflictChoice { RETURN_TO_DRAFT, DISCARD_AND_EDIT, CANCEL }
  private java.util.function.Supplier<DraftConflictChoice> draftConflictAnswerForTest;
  private final Button btnLoadAnim = new Button("Load Animation...");
  private final Button btnSaveAnim = new Button("Save");
  private final MenuItem menuSave = new MenuItem("Save (Ctrl+S)");
  private final MenuItem menuSaveAs = new MenuItem("Save As... (Ctrl+Shift+S)");
  private final Button btnLoadProject = new Button("Load Project...");
  private final Button btnExportCorr = new Button("Export Correction");
  private final Button btnSaveAs = new Button("Save As...");
  private final Button btnResetNative = new Button("Reset to Native");
  private final ComboBox<StudioCorrectionLayer.WeaponAttachMode> weaponModeBox = new ComboBox<>();
  private final float[] activeHandRelPos = new float[3];
  private final float[] activeHandRelEuler = new float[3];
  private boolean hasActiveHandRelative;

  // M2 controls
  private final Button btnInsertKey = new Button("Insert Key");
  private final Button btnDeleteKey = new Button("Delete Key");
  private final Button btnCopyKey = new Button("Copies the selected keys (or the key under the playhead) so they can be pasted elsewhere. The gaps between them are remembered.");
  private final Button btnPasteKey = new Button("Pastes the copied keys so the first one lands on the playhead. If any key is already at one of those spots nothing is pasted, so you never lose work by accident.");
  private final Button btnDupKey = new Button("Duplicate...");
  private final Button btnResetFrame = new Button("Reset Frame");
  private final CheckBox autoKeyBox = new CheckBox("Auto Key");
  private final ComboBox<StudioCorrectionLayer.Scope> scopeBox = new ComboBox<>();
  private final ComboBox<BodyRegion> regionBox = new ComboBox<>();
  private final TreeView<TrackNode> trackTree = new TreeView<>();

  // M3 controls
  private final ToggleGroup previewGroup = new ToggleGroup();
  private final ToggleButton btnModeNative = new ToggleButton("Native");
  private final ToggleButton btnModeCorrected = new ToggleButton("Corrected");
  private final ToggleButton btnModeBlended = new ToggleButton("Blended");
  private final CheckBox nativeGhostBox = new CheckBox("Native Ghost");
  private final CheckBox blendRangeBox = new CheckBox("Use fade range");
  private final Spinner<Double> blendInStartSpin = new Spinner<>(0.0, 1000.0, 0.0, 1.0);
  private final Spinner<Double> blendInEndSpin = new Spinner<>(0.0, 1000.0, 0.0, 1.0);
  private final Spinner<Double> blendOutStartSpin = new Spinner<>(0.0, 1000.0, 0.0, 1.0);
  private final Spinner<Double> blendOutEndSpin = new Spinner<>(0.0, 1000.0, 0.0, 1.0);
  private final Slider strengthSlider = new Slider(0.0, 100.0, 100.0);
  private final Label strengthLabel = new Label("100%");
  private final ComboBox<StudioCorrectionLayer.Easing> easingBox = new ComboBox<>();
  private final CheckBox holdPoseBox = new CheckBox("Hold Pose");

  private final Group trajectoryGroup = new Group();
  @FunctionalInterface
  public interface ContextSwitcher {
    void switchTo(Path rigDir, Path weaponDir, Path animFile, String character) throws Exception;

    default void switchToWithCorrection(final Path rigDir, final Path weaponDir, final Path animFile, final String character,
                                        final Path correctionFile, final String displayName, final BattleTimelineResolver.CorrectionState corrState) throws Exception {
      this.switchTo(rigDir, weaponDir, animFile, character);
    }

    default void switchDocument(final StudioRig rig, final StudioWeapon weapon, final java.util.function.Consumer<PoseStudioView> install) throws Exception {
      throw new IOException("This window cannot open a document for a different character, rig or weapon.");
    }
  }
  private ContextSwitcher contextSwitcher;
  private final StudioBattlePanel battlePanel = new StudioBattlePanel(this);
  private Path clipFile;
  private final StudioTimelineTrack timelineTrack = new StudioTimelineTrack(this);

  private record TrackNode(String label, BodyRegion region, int jointIndex) {
    @Override public String toString() { return this.label; }
  }

  public PoseStudioView(final StudioRig rig, final Path textureFile, final Path saveDir, final boolean blockingTexture) {
    this(rig, textureFile, saveDir, blockingTexture, null, null);
  }

  public PoseStudioView(final StudioRig rig, final Path textureFile, final Path saveDir, final boolean blockingTexture, final StudioWeapon weapon) {
    this(rig, textureFile, saveDir, blockingTexture, weapon, null);
  }

  public PoseStudioView(final StudioRig rig, final Path textureFile, final Path saveDir, final boolean blockingTexture, final StudioWeapon weapon, final Path animFile) {
    this.rig = rig;
    this.blockingTexture = blockingTexture;
    this.ik = new StudioIK(rig);
    this.pose = new StudioPose(rig.jointCount);
    this.nativeSamplePose = new StudioPose(rig.jointCount);
    this.launchDir = saveDir;
    final StudioFolders.Choice folder = StudioFolders.choose(saveDir, rig);
    this.saveDir = folder.folder();
    this.editorHelp = new StudioEditorHelp(this.saveDir, this::contextHelpTopic, this::say, this::notice);
    this.projectDialogs = new StudioProjectDialogs(this, this.saveDir);
    if(!folder.note().isEmpty()) {
      javafx.application.Platform.runLater(() -> this.say(folder.note()));
    }
    this.weapon = weapon;
    this.workingFile = this.saveDir.resolve(rig.character + ".working.pose.json");
    this.savedFile = this.saveDir.resolve(rig.character + ".pose.json");
    this.animWorkingFile = this.saveDir.resolve(rig.character + ".working.anim.json");
    this.animSavedFile = this.saveDir.resolve(rig.character + ".anim.json");

    this.skinPos = new float[rig.vertexCount * 3];
    this.skinNrm = new float[rig.vertexCount * 3];
    this.meshPoints = new float[rig.vertexCount * 3];
    // Keep the native mesh layout fixed across pose changes so high-poly rigs (e.g. Miranda, Haschel, Albert) never split past Prism's 65,535-vertex D3D9 limit.
    final boolean allowExplicitNormals = !Boolean.getBoolean("posestudio.computedNormals");
    this.explicitNormals = allowExplicitNormals && rig.restNormals != null && rig.restNormals.length == rig.vertexCount * 3;
    this.meshNormals = this.explicitNormals ? new float[rig.vertexCount * 3] : null;
    this.mesh = new TriangleMesh(this.explicitNormals ? VertexFormat.POINT_NORMAL_TEXCOORD : VertexFormat.POINT_TEXCOORD);
    this.mesh.getTexCoords().setAll(rig.uvs);
    final int stride = this.explicitNormals ? 3 : 2;
    final int[] faces = new int[rig.indices.length * stride];
    for(int i = 0; i < rig.indices.length; i++) {
      for(int k = 0; k < stride; k++) {
        faces[i * stride + k] = rig.indices[i];
      }
    }
    this.mesh.getFaces().setAll(faces);
    final int[] smoothing = new int[rig.indices.length / 3];
    java.util.Arrays.fill(smoothing, 1);
    this.mesh.getFaceSmoothingGroups().setAll(smoothing);
    this.meshView = new MeshView(this.mesh);
    this.meshView.setCullFace(Boolean.getBoolean("posestudio.noCull") ? CullFace.NONE : CullFace.BACK);
    this.meshView.setMouseTransparent(true);
    final PhongMaterial skin = new PhongMaterial(Color.gray(0.82));
    skin.setSpecularColor(Color.gray(0.08));
    if(textureFile != null && Files.exists(textureFile)) {
      final Image image = new Image(textureFile.toUri().toString(), 2048, 2048, true, true, !blockingTexture);
      skin.setDiffuseMap(image);
      skin.setDiffuseColor(Color.WHITE);
    }
    this.meshView.setMaterial(skin);
    this.modelGroup.getChildren().add(this.meshView);
    if(this.weapon != null) {
      this.weapon.meshView.setOnMouseClicked(e -> {
        if(e.getButton() == MouseButton.PRIMARY && e.isStillSincePress()) {
          this.select(WEAPON);
        }
        e.consume();
      });
      this.weapon.meshView.setOnMousePressed(MouseEvent::consume);
      this.modelGroup.getChildren().add(this.weapon.meshView);
    }

    float minY = Float.MAX_VALUE;
    float maxY = -Float.MAX_VALUE;
    for(int i = 0; i < rig.vertexCount; i++) {
      minY = Math.min(minY, rig.restPositions[i * 3 + 1]);
      maxY = Math.max(maxY, rig.restPositions[i * 3 + 1]);
    }
    this.unit = (float)((maxY - minY) * S / 100.0);
    this.restMinY = minY;
    this.viewportCamera = new StudioViewportCamera(rig.forward, minY, maxY, () -> {
      if(this.pos != null) {
        this.updateOverlay();
      }
    });

    // joint markers and bones (+ optional semi-transparent native ghost skeleton)
    this.markers = new Sphere[rig.jointCount];
    this.bones = new Cylinder[rig.jointCount];
    this.nativeMarkers = new Sphere[rig.jointCount];
    this.nativeBones = new Cylinder[rig.jointCount];
    for(int j = 0; j < rig.jointCount; j++) {
      if(rig.names[j].equals("neutral_bone")) {
        continue;
      }
      final int joint = j;
      final Sphere m = new Sphere(1.0, 12);
      m.setMaterial(this.matJoint);
      m.setDepthTest(DepthTest.DISABLE);
      m.setOnMouseClicked(e -> {
        if(e.getButton() == MouseButton.PRIMARY && e.isStillSincePress()) {
          this.select(joint);
        }
        e.consume();
      });
      m.setOnMousePressed(MouseEvent::consume);
      this.markers[j] = m;

      final Sphere nm = new Sphere(1.0, 8);
      nm.setMaterial(this.matNativeGhost);
      nm.setDepthTest(DepthTest.DISABLE);
      nm.setMouseTransparent(true);
      nm.setVisible(false);
      this.nativeMarkers[j] = nm;
      this.overlay.getChildren().add(nm);

      if(rig.parents[j] >= 0 && !rig.names[rig.parents[j]].equals("neutral_bone")) {
        final Cylinder b = new Cylinder(0.3, 1.0, 6);
        b.setMaterial(this.matBone);
        b.setDepthTest(DepthTest.DISABLE);
        b.setMouseTransparent(true);
        this.bones[j] = b;
        this.overlay.getChildren().add(b);

        final Cylinder nb = new Cylinder(0.22, 1.0, 6);
        nb.setMaterial(this.matNativeGhost);
        nb.setDepthTest(DepthTest.DISABLE);
        nb.setMouseTransparent(true);
        nb.setVisible(false);
        this.nativeBones[j] = nb;
        this.overlay.getChildren().add(nb);
      }
    }
    for(final Sphere m : this.markers) {
      if(m != null) {
        this.overlay.getChildren().add(m);
      }
    }

    // gizmo (semi-transparent rings with larger diameter so the joint/hand behind remains clearly visible)
    final Color[] axisColors = {Color.web("#ff4d4d"), Color.web("#4dd96b"), Color.web("#4d8dff")};
    for(int k = 0; k < 3; k++) {
      final int axis = k;
      this.ringMaterial[k] = this.flatTranslucent(axisColors[k], 0.45);
      this.ringHot[k] = this.flatTranslucent(axisColors[k].interpolate(Color.WHITE, 0.45), 0.85);
      final MeshView ring = new MeshView(torus(1.0, 0.045, 72, 10));
      ring.setMaterial(this.ringMaterial[k]);
      ring.setCullFace(CullFace.NONE);
      ring.setDepthTest(DepthTest.DISABLE);
      ring.setOnMouseEntered(e -> ring.setMaterial(this.ringHot[axis]));
      ring.setOnMouseExited(e -> {
        if(this.dragAxis != axis) {
          ring.setMaterial(this.ringMaterial[axis]);
        }
      });
      ring.setOnMousePressed(e -> {
        if(e.getButton() == MouseButton.PRIMARY) {
          final javafx.geometry.Point2D p = this.toViewPoint(e.getSceneX(), e.getSceneY());
          this.beginRingDrag(axis, p.getX(), p.getY());
        }
        e.consume();
      });
      ring.setOnMouseDragged(e -> {
        if(this.dragAxis == axis) {
          final javafx.geometry.Point2D p = this.toViewPoint(e.getSceneX(), e.getSceneY());
          this.dragRing(p.getX(), p.getY());
        }
        e.consume();
      });
      ring.setOnMouseReleased(e -> {
        this.endRingDrag();
        ring.setMaterial(this.ringMaterial[axis]);
        e.consume();
      });
      this.rings[k] = ring;
      this.gizmo.getChildren().add(ring);
    }
    this.gizmo.setVisible(false);
    this.overlay.getChildren().add(this.gizmo);
    this.buildIkGizmo(axisColors);
    this.overlay.getChildren().add(this.ikGizmo);
    this.contactPlane.setMaterial(this.flatTranslucent(Color.web("#7a8ca8"), 0.22));
    this.contactPlane.setCullFace(CullFace.NONE);
    this.contactPlane.setVisible(false);
    this.contactPlane.setMouseTransparent(true);
    this.overlay.getChildren().add(this.contactPlane);
    for(int i = 0; i < this.contactMarkers.length; i++) {
      final Sphere m = new Sphere(1.0);
      m.setMaterial(this.matContactHeld);
      m.setCullFace(CullFace.NONE);
      m.setDepthTest(DepthTest.DISABLE);
      m.setMouseTransparent(true);
      m.setVisible(false);
      this.contactMarkers[i] = m;
      this.overlay.getChildren().add(m);
    }
    this.buildGripMarkers();
    this.overlay.getChildren().addAll(this.primaryGripMarker, this.secondaryGripMarker, this.trajectoryGroup);

    final Group world = new Group(this.modelGroup, this.liveGame.observationScene(), new AmbientLight(Color.gray(0.5)), this.viewportCamera.headlight(), this.overlay, this.viewportCamera.camera());
    this.sub = new SubScene(world, 800, 700, true, SceneAntialiasing.BALANCED);
    this.sub.setCamera(this.viewportCamera.camera());
    this.sub.setFill(Color.web("#2b2f36"));
    this.viewPane.getChildren().add(this.sub);
    this.sub.widthProperty().bind(this.viewPane.widthProperty());
    this.sub.heightProperty().bind(this.viewPane.heightProperty());
    this.viewportCamera.installControls(this.sub, this.viewPane);

    this.buildUi();
    this.autosave.setOnFinished(e -> {
      if(this.clip != null) {
        this.snapshotForRecovery();
      } else {
        this.discardedPose = false;
        this.writeFile(this.workingFile, false);
      }
    });
    this.tryLoadSaved(animFile);
    this.document.saved(this.authoringState());
    this.applyExperienceMode();
    this.recompute();
    this.viewportCamera.updateCamera();
    this.updateTimelineUi();
    this.frameTimer.start();
  }

  public Parent root() {
    return this.root;
  }

  public StudioPose pose() {
    return this.pose;
  }

  public StudioRig rig() {
    return this.rig;
  }

  public SubScene subScene() {
    return this.sub;
  }

  public int selected() {
    return this.selected;
  }

  public void setContextSwitcher(final ContextSwitcher switcher) {
    this.contextSwitcher = switcher;
  }

  /** Releases resources owned by this editor. Call on the JavaFX thread. */
  public void dispose() {
    if(this.disposed) {
      return;
    }
    this.disposed = true;
    this.playing = false;
    this.frameTimer.stop();
    this.autosave.stop();
    this.autosave.setOnFinished(null);
    this.noticeTimer.stop();
    this.noticeTimer.setOnFinished(null);
    this.contextSwitcher = null;
    if(this.diagnosticsPanel != null) {
      this.diagnosticsPanel.dispose();
    }
    if(this.importedPanel != null) {
      this.importedPanel.dispose();
    }
    for(final var dialog : java.util.List.copyOf(this.importDialogs)) {
      dialog.close();
    }
    this.liveShutdown();
    this.liveGame.closeObservation();
    this.sub.widthProperty().unbind();
    this.sub.heightProperty().unbind();
    this.viewPane.getChildren().remove(this.sub);
  }

  boolean isDisposed() {
    return this.disposed;
  }

  void showImportDialog(final javafx.scene.control.Dialog<?> dialog, final Runnable onHidden) {
    if(this.disposed) {
      return;
    }
    this.importDialogs.add(dialog);
    dialog.setOnHidden(e -> {
      this.importDialogs.remove(dialog);
      onHidden.run();
    });
    dialog.show();
  }

  private WeaponImportUi weaponImportUi;
  private ImportedCharacterPanel importedPanel;

  /** Test hook: whether the viewport mesh gives JavaFX explicit normals. */
  boolean meshUsesExplicitNormals() {
    return this.explicitNormals;
  }

  /** Test hook: the titles of the inspector tabs in the order shown. */
  java.util.List<String> inspectorTabTitles() {
    return this.inspectorTabs.getTabs().stream().map(Tab::getText).toList();
  }

  /** Test hook: the Imported tab of a calibrated imported character (null otherwise). */
  ImportedCharacterPanel importedPanel() {
    return this.importedPanel;
  }

  private StudioDiagnosticsPanel diagnosticsPanel;

  /** Phase 12B.2 hook: the Diagnostics tab of a calibrated imported character (null otherwise). */
  StudioDiagnosticsPanel diagnosticsPanel() {
    return this.diagnosticsPanel;
  }

  /** Phase 12B.2: the file of the loaded clip (null when it was not loaded from a file). */
  Path clipFileForDiagnostics() {
    return this.clipFile;
  }

  /** Phase 12B.2: the loaded weapon (null when none). */
  StudioWeapon weaponForDiagnostics() {
    return this.weapon;
  }

  /** Phase 12C hook: the Package tab of a calibrated imported character (null otherwise). */
  StudioPackagePanel packagePanel() {
    return this.packagePanel;
  }

  private StudioPackagePanel packagePanel;

  /** Phase 12C: the correction scope chosen in the editor (recorded in a packaged correction). */
  StudioCorrectionLayer.Scope scopeForPackage() {
    final StudioCorrectionLayer.Scope s = this.scopeBox.getValue();
    return s != null ? s : StudioCorrectionLayer.Scope.SELECTED_JOINTS;
  }

  /** Phase 12B.2: runs {@code r} whenever the experience level is applied (wording of lists that depend on it). */
  void addModeRule(final Runnable r) {
    this.modeRules.add(r);
  }

  // ---- Phase 12A hooks for the custom weapon importer (WeaponImportUi); package-private, no behaviour of their own
  Path saveDirForImport() {
    return this.saveDir;
  }

  void importSay(final String text) {
    this.say(text);
  }

  boolean importConfirmDiscard(final String what) {
    return this.confirmDiscardUnsaved(what);
  }

  /** The open document as it is now; compare with equals to detect edits made while background work ran. */
  Object authoringStamp() {
    return this.authoringState();
  }

  /** Phase 12B.1: opens a calibrated imported character (rig folder, optional first animation) in this window. */
  void importSwitchCharacter(final Path rigDir, final Path animFile, final String character) throws Exception {
    this.switchDocumentContext(rigDir, null, animFile, character, "open an imported character");
  }

  void openPreparedImportedCharacter(final Path rigDir, final String character) throws Exception {
    if(this.contextSwitcher == null) {
      this.say("Cannot load the imported character here (no character switcher in this window).");
      return;
    }
    this.contextSwitcher.switchTo(rigDir, null, null, character);
    if(!this.disposed) {
      this.endAuthoringSession();
    }
  }

  // ---- Phase 13 hooks for the Scene Explorer (it outlives a context switch, so it always talks to the current view)

  /** The workspace root, found from the rig that is open. */
  Path explorerWorkspace() {
    return BattleAssetCatalog.findWorkspaceRoot(this.rig.rigDir);
  }

  void explorerSay(final String text) {
    this.say(text);
  }

  /** The latest live snapshot of this window's connection, or null when not connected. */
  LiveSnapshot explorerLive() {
    return this.liveGame.snapshot();
  }

  boolean hasLiveConnection() {
    return this.liveGame.hasConnection();
  }

  String explorerContextNotice(final ExplorerOpen.Plan plan) {
    if(this.hasLiveConnection() && (plan.intakeDir() != null || plan.clipFile() == null
      || !this.rig.rigDir.equals(plan.rigDir().toAbsolutePath().normalize()))) {
      return "Opening this editor context restores any temporary preview and reconnects to the game.";
    }
    return "";
  }

  void reconnectLiveContext(final PoseStudioView previous) {
    this.liveGame.reconnectFrom(previous.liveGame);
  }

  /** Chooses the live character and asks the game for the pose it is drawing (the existing Capture Current Pose). */
  void explorerCapture(final String instanceId) {
    this.liveGame.captureInstance(instanceId);
  }

  /**
   * Opens what the Scene Explorer resolved, through the same switcher and unsaved-changes question as the Battle tab. Returns false when the user kept their edits or nothing could be opened;
   * nothing is substituted.
   */
  boolean explorerOpen(final ExplorerOpen.Plan plan) {
    try {
      if(plan.intakeDir() != null) {
        CharacterImportUi.openSaved(this, plan.intakeDir());   // asks about unsaved edits itself and explains refusals
        return true;
      }
      if(this.contextSwitcher == null) {
        this.say("Cannot open here: this window has no character switcher.");
        return false;
      }
      if(plan.clipFile() != null && this.rig.rigDir.equals(plan.rigDir().toAbsolutePath().normalize())) {
        return this.loadClip(plan.clipFile());
      }
      return this.switchDocumentContext(plan.rigDir(), plan.weaponDir(), plan.clipFile(), plan.characterId(), "open " + plan.entry().title());
    } catch(final Exception ex) {
      this.say("Scene Explorer could not open " + plan.entry().title() + ": " + ex.getMessage());
      return false;
    }
  }

  boolean switchDocumentContext(final Path rigDir, final Path weaponDir, final Path clipFile, final String character, final String action) throws Exception {
    return this.switchDocumentContext(rigDir, weaponDir, clipFile, character, action, null, "", BattleTimelineResolver.CorrectionState.NONE);
  }

  boolean switchDocumentContext(final Path rigDir, final Path weaponDir, final Path clipFile, final String character, final String action,
                                final Path correctionFile, final String displayName, final BattleTimelineResolver.CorrectionState corrState) throws Exception {
    if(this.contextSwitcher == null || !this.allowDocumentReplacement(action)) {
      return false;
    }
    this.contextSwitcher.switchToWithCorrection(rigDir, weaponDir, clipFile, character, correctionFile, displayName, corrState);
    if(!this.disposed) {
      this.endAuthoringSession();
    }
    return true;
  }

  void importSwitch(final Path rigDir, final Path weaponDir, final String character) throws Exception {
    this.switchDocumentContext(rigDir, weaponDir, null, character, "open an imported weapon");
  }

  void tagForImport(final javafx.scene.Node n, final ExperienceMode min, final String name) {
    this.tag(n, min, name);
  }

  /** Test and screenshot hook: the placement panel of a loaded imported weapon (null otherwise). */
  WeaponImportUi weaponImportUi() {
    return this.weaponImportUi;
  }

  /** Test and screenshot hook: brings the named inspector tab (for example "Weapon") to the front. */
  boolean selectInspectorTab(final String text) {
    for(final Tab t : this.inspectorTabs.getTabs()) {
      if(text.equals(t.getText())) {
        this.inspectorTabs.getSelectionModel().select(t);
        return true;
      }
    }
    return false;
  }

  boolean selectInspectorTab(final InspectorTab feature) {
    final Tab tab = this.inspectorTabList.get(feature);
    if(tab != null && this.inspectorTabs.getTabs().contains(tab)) {
      this.inspectorTabs.getSelectionModel().select(tab);
      return true;
    }
    return false;
  }

  InspectorTab selectedInspectorTab() {
    final Tab tab = this.inspectorTabs.getSelectionModel().getSelectedItem();
    return tab == null ? InspectorTab.POSE : (InspectorTab)tab.getUserData();
  }

  void importWeaponChanged() {
    this.updateOverlay();
  }

  /** Called once after an imported weapon was loaded: puts it into the chosen hand so it can be seen at once. */
  public void attachImportedWeapon() {
    if(this.weapon != null && this.weapon.imported) {
      this.snapWeaponToHand(this.weapon.handJoint, this.weapon.handPoint);
      this.say("Imported weapon " + this.weapon.name + " is shown in the " + this.weapon.handJoint + ". " + StudioWeaponImporter.STATUS_TEXT);
    }
  }

  public boolean hasUnsavedChanges() {
    return this.document.dirty(this.authoringState());
  }

  javafx.beans.property.ReadOnlyStringProperty documentTitleProperty() {
    return this.documentTitle.getReadOnlyProperty();
  }

  private void refreshDocumentTitle() {
    final String filename = this.currentProjectFile == null ? "Untitled" : this.currentProjectFile.getFileName().toString();
    final boolean battle = this.clip == null ? this.rig.isBattleRig : this.clip.isBattle();
    final String character = this.rig.character.isEmpty() ? "" : Character.toUpperCase(this.rig.character.charAt(0)) + this.rig.character.substring(1);
    this.documentTitle.set("LOD Character Studio — " + filename + (this.hasUnsavedChanges() ? " *" : "")
      + " [" + character + " · " + (battle ? "Battle" : "Field") + (this.rig.imported ? " · Imported" : "") + "]");
  }

  private AuthoringState authoringState() {
    if(this.clip == null) {
      return new AuthoringState(false, "", this.pose.toJson(this.rig));
    }
    final var content = StudioProjectIO.correctionToJson(this.rig, this.clip, this.correctionLayer, this.weapon);
    content.add("contacts", this.contacts.toJson());
    content.add("constraints", this.weaponConstraint.toJson());
    final var draft = this.frameDraft();
    if(draft != null) {
      content.add("frame_draft", draft);
    }
    final boolean production = this.clip.isProduction();
    final String revision = this.projectBaselineRefs == null ? "" :
      (production ? this.projectBaselineRefs.productionSha : this.projectBaselineRefs.nativeSha);
    return new AuthoringState(production, revision, content);
  }

  private static Path autoKeyPreferenceFile() {
    return ExperienceMode.prefsPath().toAbsolutePath().resolveSibling("auto-key.txt");
  }

  /** On unless the user has turned it off. */
  static boolean autoKeyPreference() {
    try {
      return !"off".equals(Files.readString(autoKeyPreferenceFile()).strip());
    } catch(final IOException e) {
      return true;
    }
  }

  private static void saveAutoKeyPreference(final boolean on) {
    try {
      final Path file = autoKeyPreferenceFile();
      Files.createDirectories(file.getParent());
      Files.writeString(file, on ? "on" : "off");
    } catch(final IOException e) {
      // the choice still applies to this session
    }
  }

  private static String autoKeyStyle(final boolean on) {
    return on ? "-fx-text-fill: #ffd166; -fx-font-weight: bold;" : "-fx-text-fill: #c8d1dc;";
  }

  /**
   * Marks a draft from an older version that cannot be read safely ({@link StudioKeyCompose#legacyEdits}). It stays
   * exactly as stored, can be looked at or discarded, and never becomes a correction. The mark travels with the draft, so
   * saving, reopening, undo and later changes to the keys cannot turn it into a trusted draft.
   *
   * <p>Isolation: its values never enter {@link #pose}. Only {@link #drawnPose()} reads them, for the 3D view and the
   * number boxes. Everything that keys, solves, captures or writes works from {@link #pose}.
   */
  private static final String UNVERIFIED_DRAFT = "unverified_legacy";
  private static final String UNVERIFIED_DRAFT_MESSAGE = "This unsaved draft was saved by an older version and may hold partly blended values, so it cannot be added as a correction. "
    + "Your stored corrections are unchanged. To continue: press Discard draft, switch Preview to Full Strength and make the change again. Use Save As first to keep a copy of the draft.";

  private static final String UNVERIFIED_POSE_FILE_MESSAGE = "No pose file was written: this frame shows an older view-only draft. "
    + "Move to another frame, or press Discard draft, then save the pose.";

  private static boolean unverified(final com.google.gson.JsonObject draft) {
    return draft != null && draft.has(UNVERIFIED_DRAFT);
  }

  private boolean unverifiedDraftHere() {
    return unverified(this.retainedDraft) && this.retainedDraftAtPlayhead();
  }

  /** What the viewport and number boxes show: {@link #pose}, or a held older draft painted over it for inspection. */
  private StudioPose drawnPose() {
    return this.playing || this.previewMode == PreviewMode.NATIVE || !this.unverifiedDraftHere()
      ? this.pose : StudioPose.parsePoseFields(this.rig, this.retainedDraft);
  }

  StudioPose drawnPoseForTest() {
    return this.drawnPose().copy();
  }

  float[] meshPointsForTest() {
    this.flush();
    return this.meshPoints.clone();
  }

  private void restoreProjectDraft(final StudioProjectIO.Draft draft) {
    java.util.BitSet legacy = null;
    if(draft.edited() == null && !unverified(draft.frame())) {
      final float at = this.playheadKeyPos;
      final StudioPose nativePose = new StudioPose(this.rig.jointCount);
      this.clip.sample(at, nativePose);
      final StudioPose plain = new StudioPose(this.rig.jointCount);
      this.evaluatePreview(PreviewMode.BLENDED, at, nativePose, plain, 0f);
      final StudioPose full = new StudioPose(this.rig.jointCount);
      this.evaluatePreview(PreviewMode.CORRECTED, at, nativePose, full, 1f);
      final StudioPose fullBlended = new StudioPose(this.rig.jointCount);
      this.evaluatePreview(PreviewMode.BLENDED, at, nativePose, fullBlended, 1f);
      legacy = StudioKeyCompose.legacyEdits(draft.pose(), nativePose, plain, full, fullBlended, StudioKeyCompose.around(this.correctionLayer, at));
    }
    if(unverified(draft.frame()) || draft.edited() == null && legacy == null) {
      final com.google.gson.JsonObject kept = draft.frame().deepCopy();
      kept.addProperty(UNVERIFIED_DRAFT, true);
      this.retainedDraft = kept;
      this.applyPlayheadPose();
    } else {
      this.showFrameDraft(draft.pose(), draft.edited() != null ? draft.edited() : StudioKeyCompose.names(this.rig, legacy));
    }
  }

  private com.google.gson.JsonObject frameDraft() {
    if(!this.unsavedFrameEdits || unverified(this.retainedDraft)) {
      return this.retainedDraft;
    }
    final var draft = new com.google.gson.JsonObject();
    draft.addProperty("key_pos", this.playheadKeyPos);
    if(this.clip == null) {
      this.pose.writePoseFields(this.rig, draft);
      return draft;
    }
    // The correction at full strength with only the edited channels on top, so the draft is the same whatever the preview blends.
    final java.util.BitSet edited = this.editedChannels();
    final StudioPose nativePose = new StudioPose(this.rig.jointCount);
    this.clip.sample(this.playheadKeyPos, nativePose);
    final StudioPose out = new StudioPose(this.rig.jointCount);
    this.evaluatePreview(PreviewMode.CORRECTED, this.playheadKeyPos, nativePose, out, 1f);
    StudioKeyCompose.copy(edited, this.pose, out);
    out.writePoseFields(this.rig, draft);
    draft.add("edited", StudioKeyCompose.names(this.rig, edited));
    return draft;
  }

  /** Field corrections store the root as a displacement from the native hips, as the game replays it. */
  private boolean fieldRoot() {
    return this.clip != null && !this.clip.isBattle() && this.rig.bindVersion == 3;
  }

  private void evaluatePreview(final PreviewMode mode, final float keyPos, final StudioPose nativePose, final StudioPose out, final float weight) {
    final String hand = this.weapon != null ? this.weapon.handJoint : "RightHand";
    if(mode == PreviewMode.NATIVE) {
      out.set(nativePose);
    } else if(mode == PreviewMode.BLENDED && this.clip.isBattle() && ReplaySupport.of(this.rig, this.clip, this.weapon).root() && (this.weapon == null || !this.weapon.imported)) {
      this.correctionLayer.evaluateBattle(keyPos, this.clip, nativePose, out, weight, this.rig, this.weapon);
    } else if(this.fieldRoot()) {
      this.correctionLayer.evaluateField(keyPos, nativePose, out, weight, this.rig, hand);
    } else {
      this.correctionLayer.evaluate(keyPos, nativePose, out, weight, this.rig, hand);
    }
  }

  private Basis basis() {
    if(this.basis == null || this.basis.playhead() != this.playheadKeyPos) {
      final float at = this.playheadKeyPos;
      final StudioPose nativePose = new StudioPose(this.rig.jointCount);
      this.clip.sample(at, nativePose);
      final float weight = this.previewMode == PreviewMode.BLENDED ? this.correctionLayer.blendWeightAt(at) : 1f;
      final StudioPose shown = new StudioPose(this.rig.jointCount);
      this.evaluatePreview(this.previewMode, at, nativePose, shown, weight);
      java.util.BitSet locked = new java.util.BitSet();
      final boolean partly = this.previewMode == PreviewMode.NATIVE || this.previewMode == PreviewMode.BLENDED && weight < 1f - 1e-4f;
      if(partly && !this.correctionLayer.keyframes.isEmpty()) {
        final StudioPose full = new StudioPose(this.rig.jointCount);
        this.evaluatePreview(this.previewMode == PreviewMode.NATIVE ? PreviewMode.CORRECTED : PreviewMode.BLENDED, at, nativePose, full, 1f);
        locked = StudioKeyCompose.differing(shown, full);
      }
      locked.andNot(this.touched);
      this.basis = new Basis(at, shown, locked);
    }
    return this.basis;
  }

  /** What a key or draft takes from the screen: the user's edits, and what held contacts solved on channels shown at full strength. */
  private java.util.BitSet editedChannels() {
    final Basis b = this.basis();
    final java.util.BitSet out = StudioKeyCompose.differing(this.pose, b.shown());
    out.andNot(b.locked());
    out.or(this.touched);
    return out;
  }

  /** Only the listed channels are the user's: a draft never claims a channel by differing from the screen. */
  private void overlayDraft(final StudioPose draft, final com.google.gson.JsonArray edited) {
    final Basis b = this.basis();
    this.touched = edited == null ? new java.util.BitSet() : StudioKeyCompose.parse(this.rig, edited);
    StudioKeyCompose.copy(this.touched, draft, this.pose);
    b.locked().andNot(this.touched);
  }

  private static com.google.gson.JsonArray editedList(final com.google.gson.JsonObject draft) {
    return !unverified(draft) && draft.has("edited") && draft.get("edited").isJsonArray() ? draft.getAsJsonArray("edited") : null;
  }

  /** Test hook (Phase 13): answers the "discard unsaved edits?" question without a dialog. Null in normal use. */
  private java.util.function.Predicate<String> discardAnswerForTest;

  void setDiscardAnswerForTest(final java.util.function.Predicate<String> answer) {
    this.discardAnswerForTest = answer;
  }

  /** Test hook (Phase 13): marks an unsaved edit as an interactive edit would. */
  void markUnsavedForTest() {
    if(this.clip == null) {
      this.pose.rootOffset[0] += 0.01f;
    } else {
      this.unsavedFrameEdits = true;
    }
  }

  private boolean confirmDiscardUnsaved(final String actionLabel) {
    return this.document.allow(this.authoringState(), () -> {
      final DocumentTransition.Choice choice = this.askAboutEdits(actionLabel);
      this.discardedPose = choice == DocumentTransition.Choice.DISCARD && this.clip == null;
      return choice;
    }, () -> this.clip != null ? this.saveProject() : this.writeFile(this.savedFile, true));
  }

  private DocumentTransition.Choice askAboutEdits(final String actionLabel) {
    if(this.discardAnswerForTest != null) {
      return this.discardAnswerForTest.test(actionLabel) ? DocumentTransition.Choice.DISCARD : DocumentTransition.Choice.CANCEL;
    }
    if(this.root.getScene() == null || this.root.getScene().getWindow() == null || !this.root.getScene().getWindow().isShowing()) {
      return DocumentTransition.Choice.CANCEL;
    }
    final ButtonType save = new ButtonType("Save", javafx.scene.control.ButtonBar.ButtonData.YES);
    final ButtonType discard = new ButtonType("Discard", javafx.scene.control.ButtonBar.ButtonData.NO);
    final Alert alert = mkAlert(Alert.AlertType.CONFIRMATION,
      "Save your edits before you " + actionLabel + "?", save, discard, ButtonType.CANCEL);
    alert.initOwner(this.root.getScene().getWindow());
    alert.setTitle("Unsaved Changes");
    alert.setHeaderText("Unsaved changes");
    final ButtonType answer = alert.showAndWait().orElse(ButtonType.CANCEL);
    return answer == save ? DocumentTransition.Choice.SAVE : answer == discard ? DocumentTransition.Choice.DISCARD : DocumentTransition.Choice.CANCEL;
  }

  boolean allowDocumentReplacement(final String action) {
    return !this.disposed && this.confirmDiscardUnsaved(action);
  }

  void retireAfterTransition() {
    if(!this.disposed) {
      this.endAuthoringSession();
      this.dispose();
    }
  }

  void endAuthoringSession() {
    this.autosave.stop();
    this.clearRecovery();
    // Without an animation the autosave is the working pose, which the next launch loads: a discarded pose must not stay there.
    if(this.discardedPose && Files.exists(this.workingFile)) {
      try {
        AuthoringFile.removeRecovery(this.workingFile, this.workingPoseRevision);
      } catch(final IOException e) {
        this.say("Could not remove the discarded working pose: " + e.getMessage());
      }
    }
    this.discardedPose = false;
  }

  // ---- materials and shapes

  private PhongMaterial flat(final Color c) {
    final PhongMaterial m = new PhongMaterial(Color.BLACK);
    m.setSpecularColor(Color.BLACK);
    final javafx.scene.image.WritableImage img = new javafx.scene.image.WritableImage(1, 1);
    img.getPixelWriter().setColor(0, 0, c);
    m.setSelfIlluminationMap(img);
    return m;
  }

  private PhongMaterial flatTranslucent(final Color c, final double alpha) {
    final Color ca = new Color(c.getRed(), c.getGreen(), c.getBlue(), alpha);
    final PhongMaterial m = new PhongMaterial(ca);
    m.setSpecularColor(Color.TRANSPARENT);
    return m;
  }

  /** Torus around the local Z axis (ring in the XY plane). */
  private static TriangleMesh torus(final double major, final double minor, final int around, final int tube) {
    final TriangleMesh t = new TriangleMesh(VertexFormat.POINT_TEXCOORD);
    final float[] pts = new float[around * tube * 3];
    for(int i = 0; i < around; i++) {
      final double a = 2 * Math.PI * i / around;
      for(int k = 0; k < tube; k++) {
        final double b = 2 * Math.PI * k / tube;
        final double r = major + minor * Math.cos(b);
        final int o = (i * tube + k) * 3;
        pts[o] = (float)(r * Math.cos(a));
        pts[o + 1] = (float)(r * Math.sin(a));
        pts[o + 2] = (float)(minor * Math.sin(b));
      }
    }
    t.getPoints().setAll(pts);
    t.getTexCoords().setAll(0, 0);
    final int[] f = new int[around * tube * 12];
    int n = 0;
    for(int i = 0; i < around; i++) {
      for(int k = 0; k < tube; k++) {
        final int i2 = (i + 1) % around;
        final int k2 = (k + 1) % tube;
        final int a = i * tube + k;
        final int b = i2 * tube + k;
        final int c = i2 * tube + k2;
        final int d = i * tube + k2;
        f[n++] = a; f[n++] = 0; f[n++] = b; f[n++] = 0; f[n++] = c; f[n++] = 0;
        f[n++] = a; f[n++] = 0; f[n++] = c; f[n++] = 0; f[n++] = d; f[n++] = 0;
      }
    }
    t.getFaces().setAll(f);
    return t;
  }

  // ---- coordinate helpers

  private static Vector3f toScene(final Vector3f src) {
    return new Vector3f((float)(src.x * S), (float)(-src.y * S), (float)(-src.z * S));
  }

  private static Affine affine(final Vector3f xAxis, final Vector3f yAxis, final Vector3f zAxis, final Vector3f origin) {
    return new Affine(xAxis.x, yAxis.x, zAxis.x, origin.x, xAxis.y, yAxis.y, zAxis.y, origin.y, xAxis.z, yAxis.z, zAxis.z, origin.z);
  }

  private static Vector3f perpendicular(final Vector3f v) {
    final Vector3f ref = Math.abs(v.y) < 0.9f ? new Vector3f(0, 1, 0) : new Vector3f(1, 0, 0);
    return new Vector3f(ref).cross(v).normalize();
  }

  // ---- pose -> scene

  public void markDirty() {
    // Judged before held contacts re-solve their limbs: the solver moving a joint is not the user editing it.
    final boolean edited = this.shownPose == null || !samePose(this.pose, this.shownPose);
    this.enforceContacts();
    this.dirty = true;
    if(edited || this.contactAction) {
      this.syncPoseToActiveKeyframe(edited);
    } else {
      this.shownPose = this.pose.copy();
    }
    if(this.clip == null && this.documentTitle.get() != null) {
      this.refreshDocumentTitle();
    }
  }

  /**
   * Re-skins the shown pose after the rig's skin weights were swapped in memory (Weight Optimizer V3 preview). Unlike {@link #markDirty()} it neither enforces contacts nor writes the pose into the
   * active keyframe, so previewing a skin can never change or prompt about the user's draft.
   */
  void refreshAfterSkinSwap() {
    this.dirty = true;
    this.flush();
  }

  /** Applies a pending pose change to the model and overlays (called once per frame; tests call it directly). */
  public void flush() {
    if(this.dirty) {
      this.dirty = false;
      this.recompute();
    }
  }

  /** Rotations, joint positions and floor shift of a pose, with its mesh skinned into the scratch buffers. */
  private void solve(final StudioPose of) {
    this.rot = this.rig.rotations(of.euler);
    final Vector3f[] p = this.clip == null ? this.rig.positions(this.rot) : this.clip.skinJointPositions(this.rig, this.rot, this.playheadKeyPos);
    this.rig.skin(this.rot, p, this.skinPos, this.skinNrm, this.clip != null && this.clip.usesDualQuaternionSkinning());
    // pelvis translation, or the vertical shift that keeps the lowest point of the model on the rest floor
    float shiftY = of.rootOffset[1];
    if(of.ground) {
      float low = Float.MAX_VALUE;
      for(int i = 1; i < this.skinPos.length; i += 3) {
        low = Math.min(low, this.skinPos[i]);
      }
      shiftY = this.frozenShiftY != null ? this.frozenShiftY : this.restMinY - low;
    }
    this.lastShiftY = shiftY;
    final Vector3f shift = new Vector3f(of.rootOffset[0], shiftY, of.rootOffset[2]);
    for(final Vector3f v : p) {
      v.add(shift);
    }
    this.pos = p;
  }

  private void recompute() {
    this.solve(this.pose);
    if(!this.samplingClip
      && this.weapon != null
      && !this.weaponConstraint.isTwoHandedActive()
      && this.weaponModeBox.getValue() == StudioCorrectionLayer.WeaponAttachMode.HAND_RELATIVE) {
      if(!this.hasActiveHandRelative) {
        this.captureActiveHandRelative();
      } else {
        this.applyActiveHandRelative(this.rot, this.pos);
        if(this.shownPose != null) {
          // the weapon following the hand is part of drawing, not a user edit
          System.arraycopy(this.pose.weaponPos, 0, this.shownPose.weaponPos, 0, 3);
          System.arraycopy(this.pose.weaponEuler, 0, this.shownPose.weaponEuler, 0, 3);
        }
      }
    }
    // A held older draft is painted from here on; the tools keep the joints and floor shift of the working pose.
    final StudioPose drawn = this.drawnPose();
    final Matrix3f[] workingRot = this.rot;
    final Vector3f[] workingPos = this.pos;
    final float workingShiftY = this.lastShiftY;
    if(drawn != this.pose) {
      this.solve(drawn);
    }
    final Vector3f shift = new Vector3f(drawn.rootOffset[0], this.lastShiftY, drawn.rootOffset[2]);
    this.markerPos = this.pos;
    this.rot = workingRot;
    this.pos = workingPos;
    this.lastShiftY = workingShiftY;
    for(int i = 0; i < this.skinPos.length; i += 3) {
      this.meshPoints[i] = (float)((this.skinPos[i] + shift.x) * S);
      this.meshPoints[i + 1] = (float)(-(this.skinPos[i + 1] + shift.y) * S);
      this.meshPoints[i + 2] = (float)(-(this.skinPos[i + 2] + shift.z) * S);
    }
    if(this.explicitNormals) {
      for(int i = 0; i < this.skinNrm.length; i += 3) {
        this.meshNormals[i] = this.skinNrm[i];
        this.meshNormals[i + 1] = -this.skinNrm[i + 1];
        this.meshNormals[i + 2] = -this.skinNrm[i + 2];
      }
      this.mesh.getNormals().setAll(this.meshNormals);
    }
    this.mesh.getPoints().setAll(this.meshPoints);
    if(this.weapon != null) {
      this.weapon.applyTransform(drawn.weaponEuler, drawn.weaponPos);
      this.weapon.meshView.setVisible(drawn.weaponVisible && this.showWeapon.isSelected());
    }
    this.updateOverlay();
  }

  private void updateOverlay() {
    final float k = this.viewportCamera.zoomFactor();
    for(int j = 0; j < this.rig.jointCount; j++) {
      final Sphere m = this.markers[j];
      if(m == null) {
        continue;
      }
      final boolean visible = this.showSkeleton.isSelected() && (this.showFingers.isSelected() || !this.rig.isFinger(j));
      m.setVisible(visible);
      final Vector3f p = toScene(this.markerPos[j]);
      final double r = (this.rig.isFinger(j) ? 0.35 : 0.9) * this.unit * k * (j == this.selected ? 1.5 : 1.0);
      m.setTranslateX(p.x);
      m.setTranslateY(p.y);
      m.setTranslateZ(p.z);
      m.setScaleX(r);
      m.setScaleY(r);
      m.setScaleZ(r);
      m.setMaterial(j == this.selected ? this.matSelected : this.rig.isFinger(j) ? this.matFinger : this.matJoint);
      final Cylinder b = this.bones[j];
      if(b != null) {
        b.setVisible(visible);
        final Vector3f a = toScene(this.markerPos[this.rig.parents[j]]);
        final Vector3f d = new Vector3f(p).sub(a);
        final float len = d.length();
        if(len > 1e-4f) {
          final Vector3f y = new Vector3f(d).div(len);
          final Vector3f x = perpendicular(y);
          final Vector3f z = new Vector3f(x).cross(y);
          final float th = this.unit * k * 0.45f;
          b.getTransforms().setAll(affine(new Vector3f(x).mul(th), new Vector3f(y).mul(len), new Vector3f(z).mul(th), new Vector3f(a).add(p).mul(0.5f)));
        }
      }
    }
    this.updateNativeGhostOverlay(k);
    this.updateGripMarkers(k);
    this.updateContactOverlay(k);
    this.updateGizmo();
  }

  private void updateNativeGhostOverlay(final float k) {
    final boolean ghost = this.nativeGhostBox.isSelected() && this.clip != null && this.showSkeleton.isSelected();
    if(!ghost) {
      for(int j = 0; j < this.rig.jointCount; j++) {
        if(this.nativeMarkers[j] != null) this.nativeMarkers[j].setVisible(false);
        if(this.nativeBones[j] != null) this.nativeBones[j].setVisible(false);
      }
      return;
    }
    final Matrix3f[] nRot = this.rig.rotations(this.nativeSamplePose.euler);
    final Vector3f[] nPos = this.clip.skinJointPositions(this.rig, nRot, this.playheadKeyPos);
    final Vector3f shift = new Vector3f(this.nativeSamplePose.rootOffset[0], this.lastShiftY, this.nativeSamplePose.rootOffset[2]);
    for(final Vector3f v : nPos) {
      v.add(shift);
    }
    for(int j = 0; j < this.rig.jointCount; j++) {
      final Sphere nm = this.nativeMarkers[j];
      if(nm == null) continue;
      final boolean visible = this.showFingers.isSelected() || !this.rig.isFinger(j);
      nm.setVisible(visible);
      final Vector3f p = toScene(nPos[j]);
      final double r = (this.rig.isFinger(j) ? 0.30 : 0.72) * this.unit * k;
      nm.setTranslateX(p.x);
      nm.setTranslateY(p.y);
      nm.setTranslateZ(p.z);
      nm.setScaleX(r);
      nm.setScaleY(r);
      nm.setScaleZ(r);
      final Cylinder nb = this.nativeBones[j];
      if(nb != null) {
        nb.setVisible(visible);
        final Vector3f a = toScene(nPos[this.rig.parents[j]]);
        final Vector3f d = new Vector3f(p).sub(a);
        final float len = d.length();
        if(len > 1e-4f) {
          final Vector3f y = new Vector3f(d).div(len);
          final Vector3f x = perpendicular(y);
          final Vector3f z = new Vector3f(x).cross(y);
          final float th = this.unit * k * 0.32f;
          nb.getTransforms().setAll(affine(new Vector3f(x).mul(th), new Vector3f(y).mul(len), new Vector3f(z).mul(th), new Vector3f(a).add(p).mul(0.5f)));
        }
      }
    }
    this.updateTrajectoryOverlay();
  }

  void updateTrajectoryOverlay() {
    this.trajectoryGroup.getChildren().clear();
    if(!this.battlePanel.showsTrajectory() || this.clip == null || this.clip.keyframeCount() < 2) {
      this.trajectoryGroup.setVisible(false);
      return;
    }
    this.trajectoryGroup.setVisible(true);
    final int hipsIdx = Math.max(0, this.rig.indexOf("Hips"));
    final Vector3f baseHips = new Vector3f(this.rig.pivots[hipsIdx]);
    final PhongMaterial pathMat = this.flat(Color.web("#38d9f5"));
    final PhongMaterial keyMat = this.flat(Color.web("#ffd166"));
    final PhongMaterial curMat = this.flat(Color.web("#ff5c5c"));
    final int nearestKey = Math.round(this.playheadKeyPos);
    Vector3f prevScene = null;
    for(int i = 0; i < this.clip.keyframeCount(); i++) {
      final StudioPose kp = this.clip.keyframes.get(i).pose;
      final Vector3f src = new Vector3f(baseHips).add(kp.rootOffset[0], kp.rootOffset[1], kp.rootOffset[2]);
      final Vector3f sc = toScene(src);
      final Sphere dot = new Sphere(i == nearestKey ? 1.8 * this.unit : 1.1 * this.unit);
      dot.setMaterial(i == nearestKey ? curMat : keyMat);
      dot.setTranslateX(sc.x);
      dot.setTranslateY(sc.y);
      dot.setTranslateZ(sc.z);
      this.trajectoryGroup.getChildren().add(dot);
      if(prevScene != null) {
        final Vector3f d = new Vector3f(sc).sub(prevScene);
        final float len = d.length();
        if(len > 1e-3f) {
          final Vector3f y = new Vector3f(d).div(len);
          final Vector3f x = perpendicular(y);
          final Vector3f z = new Vector3f(x).cross(y);
          final float th = 0.45f * this.unit;
          final Cylinder seg = new Cylinder(1.0, 1.0);
          seg.setMaterial(pathMat);
          seg.getTransforms().setAll(affine(new Vector3f(x).mul(th), new Vector3f(y).mul(len), new Vector3f(z).mul(th), new Vector3f(prevScene).add(sc).mul(0.5f)));
          this.trajectoryGroup.getChildren().add(seg);
        }
      }
      prevScene = sc;
    }
  }

  private Point2D projectLocal(final Vector3f src) {
    return this.viewportCamera.projectLocal(src, this.sub);
  }

  /** Screen position (scene coordinates) of a point in the rig's source frame; null if it is behind the camera. Used by tests to aim synthetic mouse events. */
  public Point2D projectToScene(final Vector3f src) {
    final Point2D p = this.viewportCamera.projectLocal(src, this.sub);
    return p == null ? null : this.sub.localToScene(p);
  }

  /** Looks at the model from the given direction in source coordinates. */
  public void lookFrom(final Vector3f dir) {
    this.viewportCamera.lookFrom(dir);
  }

  /** The three gizmo rings (X, Y, Z), for tests. */
  public MeshView ring(final int k) {
    return this.rings[k];
  }

  /** Centre of the gizmo and the world axis and radius (metres) of ring k, for tests. */
  public Vector3f[] ringGeometry(final int k) {
    final float radius = this.unit * 12f * this.viewportCamera.zoomFactor() / (float)S;
    return new Vector3f[] {new Vector3f(this.pos[this.selected]), this.ringAxis(k), new Vector3f(radius, 0, 0)};
  }

  public Matrix3f[] rotationsNow() {
    this.flush();
    return this.rot;
  }

  /** Window (scene) coordinates to viewport coordinates. */
  private javafx.geometry.Point2D toViewPoint(final double sceneX, final double sceneY) {
    return this.sub.sceneToLocal(sceneX, sceneY);
  }

  /** Axis of ring k (source frame): the bone-frame axis as currently posed, or the world axis. */
  private Vector3f ringAxis(final int k) {
    if(this.selected == WEAPON) {
      if(this.worldAxes.isSelected()) {
        return new Vector3f(k == 0 ? 1 : 0, k == 1 ? 1 : 0, k == 2 ? 1 : 0);
      }
      final Matrix3f wf = StudioRig.eulerMatrix(this.pose.weaponEuler[0], this.pose.weaponEuler[1], this.pose.weaponEuler[2]);
      return wf.getColumn(k, new Vector3f()).normalize();
    }
    if(this.worldAxes.isSelected() || this.selected < 0) {
      return new Vector3f(k == 0 ? 1 : 0, k == 1 ? 1 : 0, k == 2 ? 1 : 0);
    }
    final Matrix3f frame = new Matrix3f(this.rot[this.selected]).mul(this.rig.frame(this.selected));
    return frame.getColumn(k, new Vector3f()).normalize();
  }

  private void buildIkGizmo(final Color[] axisColors) {
    this.ikTargetSphere.setMaterial(this.matIkReachable);
    this.ikTargetSphere.setCullFace(CullFace.NONE);
    this.ikTargetSphere.setDepthTest(DepthTest.DISABLE);
    this.ikGizmo.getChildren().add(this.ikTargetSphere);
    for(int k = 0; k < 3; k++) {
      final int axis = k;
      final Cylinder shaft = new Cylinder(1.0, 1.0);
      shaft.setMaterial(this.ringMaterial[k]);
      shaft.setCullFace(CullFace.NONE);
      shaft.setDepthTest(DepthTest.DISABLE);
      final Sphere tip = new Sphere(1.0);
      tip.setMaterial(this.ringHot[k]);
      tip.setCullFace(CullFace.NONE);
      tip.setDepthTest(DepthTest.DISABLE);
      for(final javafx.scene.Node handle : new javafx.scene.Node[] {shaft, tip}) {
        handle.setOnMouseEntered(e -> shaft.setMaterial(this.ringHot[axis]));
        handle.setOnMouseExited(e -> {
          if(this.ikDragAxis != axis) {
            shaft.setMaterial(this.ringMaterial[axis]);
          }
        });
        handle.setOnMousePressed(e -> {
          if(e.getButton() == MouseButton.PRIMARY) {
            final Point2D p = this.toViewPoint(e.getSceneX(), e.getSceneY());
            this.beginIkDrag(axis, p.getX(), p.getY());
          }
          e.consume();
        });
        handle.setOnMouseDragged(e -> {
          if(this.ikDragAxis == axis) {
            final Point2D p = this.toViewPoint(e.getSceneX(), e.getSceneY());
            this.dragIk(p.getX(), p.getY());
          }
          e.consume();
        });
        handle.setOnMouseReleased(e -> {
          this.endIkDrag();
          shaft.setMaterial(this.ringMaterial[axis]);
          e.consume();
        });
      }
      this.ikAxisShafts[k] = shaft;
      this.ikAxisTips[k] = tip;
      this.ikGizmo.getChildren().addAll(shaft, tip);
    }
    this.ikGizmo.setVisible(false);
  }

  private void buildGripMarkers() {
    for(int i = 0; i < 2; i++) {
      final int idx = i;
      final Sphere s = i == 0 ? this.primaryGripMarker : this.secondaryGripMarker;
      s.setCullFace(CullFace.NONE);
      s.setDepthTest(DepthTest.DISABLE);
      s.setVisible(false);
      s.setOnMouseClicked(e -> {
        if(e.getButton() == MouseButton.PRIMARY) {
          this.selectedGripIndex = idx;
          final StudioWeaponConstraint.Grip g = idx == 0 ? this.weaponConstraint.primary : this.weaponConstraint.secondary;
          final StudioIK.Chain c = this.ik.chain(g.limb);
          if(c != null) {
            this.select(c.end);
          } else {
            this.updateOverlay();
          }
          e.consume();
        }
      });
      s.setOnMousePressed(MouseEvent::consume);
    }
  }

  private void updateGripMarkers(final float zoom) {
    final boolean show = this.weapon != null && this.showWeapon.isSelected();
    final Vector3f wPos = new Vector3f(this.pose.weaponPos[0], this.pose.weaponPos[1], this.pose.weaponPos[2]);
    final Matrix3f wRot = StudioRig.eulerMatrix(this.pose.weaponEuler[0], this.pose.weaponEuler[1], this.pose.weaponEuler[2]);
    final Matrix3f tmpR = new Matrix3f();
    for(int i = 0; i < 2; i++) {
      final Sphere m = i == 0 ? this.primaryGripMarker : this.secondaryGripMarker;
      final StudioWeaponConstraint.Grip g = i == 0 ? this.weaponConstraint.primary : this.weaponConstraint.secondary;
      if(!show || !g.captured) {
        m.setVisible(false);
        continue;
      }
      g.targetWorld(wPos, wRot, g.lastTargetWorld, tmpR);
      final Vector3f sc = toScene(g.lastTargetWorld);
      final float r = this.unit * (this.selectedGripIndex == i ? 1.45f : 1.05f) * zoom;
      m.setTranslateX(sc.x);
      m.setTranslateY(sc.y);
      m.setTranslateZ(sc.z);
      m.setScaleX(r);
      m.setScaleY(r);
      m.setScaleZ(r);
      if(this.selectedGripIndex == i) {
        m.setMaterial(this.matSelected);
      } else if(!g.locked) {
        m.setMaterial(this.matBone);
      } else {
        m.setMaterial(g.reachable ? this.matIkReachable : this.matIkUnreachable);
      }
      m.setVisible(true);
    }
  }

  private void updateGizmo() {
    final boolean showWeapon = this.selected == WEAPON && this.weapon != null;
    final boolean showIk = (this.ikMode && this.activeIkLimb != null && !showWeapon) || showWeapon;
    this.ikGizmo.setVisible(showIk);
    if(showIk) {
      final float zoom = this.viewportCamera.zoomFactor();
      final float len = this.unit * 13f * zoom;
      final float thick = this.unit * 0.45f * zoom;
      final float tipR = this.unit * 1.15f * zoom;
      final Vector3f worldCenter = showWeapon
        ? new Vector3f(this.pose.weaponPos[0], this.pose.weaponPos[1], this.pose.weaponPos[2])
        : this.ikTargetWorld;
      final Vector3f center = toScene(worldCenter);
      this.ikTargetSphere.setTranslateX(center.x);
      this.ikTargetSphere.setTranslateY(center.y);
      this.ikTargetSphere.setTranslateZ(center.z);
      final float tr = this.unit * 1.25f * zoom;
      this.ikTargetSphere.setScaleX(tr);
      this.ikTargetSphere.setScaleY(tr);
      this.ikTargetSphere.setScaleZ(tr);
      this.ikTargetSphere.setVisible(!showWeapon);
      this.ikTargetSphere.setMaterial(this.ikResult.solved && !this.ikResult.reachable ? this.matIkUnreachable : this.matIkReachable);
      for(int k = 0; k < 3; k++) {
        final Vector3f a = new Vector3f(k == 0 ? 1 : 0, k == 1 ? 1 : 0, k == 2 ? 1 : 0);
        final Vector3f as = new Vector3f(a.x, -a.y, -a.z).normalize();
        final Vector3f u = perpendicular(as);
        final Vector3f v = new Vector3f(as).cross(u).normalize();
        final Vector3f mid = new Vector3f(center).fma(len * 0.5f, as);
        this.ikAxisShafts[k].getTransforms().setAll(affine(new Vector3f(u).mul(thick), new Vector3f(as).mul(len), new Vector3f(v).mul(thick), mid));
        final Vector3f tipPos = new Vector3f(center).fma(len, as);
        this.ikAxisTips[k].setTranslateX(tipPos.x);
        this.ikAxisTips[k].setTranslateY(tipPos.y);
        this.ikAxisTips[k].setTranslateZ(tipPos.z);
        this.ikAxisTips[k].setScaleX(tipR);
        this.ikAxisTips[k].setScaleY(tipR);
        this.ikAxisTips[k].setScaleZ(tipR);
      }
      if(!showWeapon) {
        this.gizmo.setVisible(false);
        return;
      }
    }
    this.gizmo.setVisible(this.selected >= 0 || showWeapon);
    if(this.selected < 0 && !showWeapon) {
      return;
    }
    final float radius = this.unit * 12f * 1.2f * this.viewportCamera.zoomFactor();
    final Vector3f center = toScene(this.selected == WEAPON ? new Vector3f(this.pose.weaponPos[0], this.pose.weaponPos[1], this.pose.weaponPos[2]) : this.pos[this.selected]);
    for(int k = 0; k < 3; k++) {
      final Vector3f a = this.ringAxis(k);
      final Vector3f u = perpendicular(a);
      final Vector3f v = new Vector3f(a).cross(u);
      // rings are built around local Z; source-frame vectors are converted to the scene frame (x, -y, -z)
      final Vector3f as = new Vector3f(a.x, -a.y, -a.z);
      final Vector3f us = new Vector3f(u.x, -u.y, -u.z);
      final Vector3f vs = new Vector3f(v.x, -v.y, -v.z);
      this.rings[k].getTransforms().setAll(affine(new Vector3f(us).mul(radius), new Vector3f(vs).mul(radius), new Vector3f(as).mul(radius), center));
    }
  }

  // ---- selection

  public void select(final int j) {
    this.selected = j;
    this.syncPartsList(j);
    this.updateCapabilityState();
    if(this.ikMode && j >= 0) {
      final StudioIK.Limb limb = this.ik.limbForEndJoint(j);
      if(limb != null && limb != this.activeIkLimb) {
        this.initIkLimbFromPose(limb);
      }
    }
    this.refreshControls();
    this.updateOverlay();
    if(j >= 0) {
      final TreeItem<Integer> item = this.findItem(this.tree.getRoot(), j);
      if(item != null) {
        this.tree.getSelectionModel().select(item);
      }
    }
  }

  private TreeItem<Integer> findItem(final TreeItem<Integer> from, final int j) {
    if(from == null) {
      return null;
    }
    if(from.getValue() == j) {
      return from;
    }
    for(final TreeItem<Integer> c : from.getChildren()) {
      final TreeItem<Integer> f = this.findItem(c, j);
      if(f != null) {
        return f;
      }
    }
    return null;
  }

  // ---- editing

  // ================= Phase 9.1: experience modes, guided tasks, help (display only: no authoring state is read or written here) =================

  void tag(final javafx.scene.Node n, final ExperienceMode min, final String name) {
    this.modeNodes.put(name, n);
    this.modeRules.add(() -> showNode(n, this.mode.atLeast(min)));
  }

  void rule(final String name, final javafx.scene.Node n, final java.util.function.BooleanSupplier shown) {
    this.modeNodes.put(name, n);
    this.modeRules.add(() -> showNode(n, shown.getAsBoolean()));
  }

  static void showNode(final javafx.scene.Node n, final boolean visible) {
    n.setVisible(visible);
    n.setManaged(visible);
  }

  public ExperienceMode experienceMode() {
    return this.mode;
  }

  /** Test and inspection hook: is the named control currently shown (visible and laid out)? Unknown names are false. */
  boolean isControlShown(final String name) {
    final javafx.scene.Node n = this.modeNodes.get(name);
    return n != null && n.isVisible() && n.isManaged();
  }

  java.util.Set<String> controlNames() {
    return this.modeNodes.keySet();
  }

  /** Switches the interface level. Only visibility and wording change; the choice is saved to the separate preference file. */
  public void setExperienceMode(final ExperienceMode m) {
    this.mode = m;
    if(this.modeBox.getValue() != m) {
      this.modeBox.setValue(m);
    }
    this.guideLabel.setVisible(false);
    this.guideLabel.setManaged(false);
    this.applyExperienceMode();
    ExperienceMode.save(m);
    this.say("View: " + m.label + ". " + m.description);
  }

  private boolean ikSupported() {
    return this.ik != null && this.ik.chain(StudioIK.Limb.RIGHT_ARM) != null && this.ik.chain(StudioIK.Limb.LEFT_ARM) != null;
  }

  private boolean battleCapable() {
    return this.rig.isBattleRig || (this.clip != null && this.clip.isBattle());
  }

  private String w(final String advanced, final String friendly) {
    return this.mode == ExperienceMode.ADVANCED ? advanced : friendly;
  }

  void applyExperienceMode() {
    final boolean adv = this.mode == ExperienceMode.ADVANCED;
    for(final Runnable r : this.modeRules) {
      r.run();
    }
    // capability-aware (non-Advanced hides what this character or animation cannot do; Advanced keeps the full existing set)
    showNode(this.btnModeIk, adv || this.ikSupported());
    showNode(this.btnBakeGrips, this.mode.atLeast(ExperienceMode.INTERMEDIATE) && this.weapon != null && (this.clip == null || this.replaySupport().weapon()));
    // tabs
    final java.util.List<Tab> want = new java.util.ArrayList<>();
    for(final var feature : this.inspectorTabList.entrySet()) {
      final boolean shown = switch(feature.getKey()) {
        case IK -> adv || this.ikSupported();
        case WEAPON -> adv || (this.weapon != null && (this.weapon.imported || this.clip == null || this.replaySupport().weapon()));
        case BATTLE -> adv || (this.mode.atLeast(ExperienceMode.INTERMEDIATE) && this.battleCapable());
        default -> true;
      };
      if(shown) {
        want.add(feature.getValue());
      }
    }
    this.inspectorTabList.get(InspectorTab.IK).setText(this.w("IK", "Hands & feet"));
    this.inspectorTabList.get(InspectorTab.BATTLE).setText(this.w("Battle", "Character Library"));
    if(!want.equals(this.inspectorTabs.getTabs())) {
      final Tab sel = this.inspectorTabs.getSelectionModel().getSelectedItem();
      this.inspectorTabs.getTabs().setAll(want);
      this.inspectorTabs.getSelectionModel().select(sel != null && want.contains(sel) ? sel : want.get(0));
    }
    // wording (the persisted names, enum values and file fields never change)
    this.btnModeFk.setText(this.w("FK — Rotate joints", "Rotate joints"));
    this.btnModeIk.setText(this.w("IK — Move hands and feet", "Move hands and feet"));
    this.btnModeFk.setTooltip(tip("Rotate joints: pick a body part and turn it with the sliders or the coloured rings. (Technical name: forward kinematics, FK.)"));
    this.btnModeIk.setTooltip(tip("Move hands and feet: drag a hand or foot and the elbow or knee follows. (Technical name: inverse kinematics, IK.)"));
    this.btnInsertKey.setText(this.w("Insert Key", "Add correction"));
    this.btnInsertKey.setTooltip(tip("Add or update the correction at this frame (K). The scope determines which parts of the pose are recorded."));
    this.btnDeleteKey.setText(this.w("Delete Key", "Delete correction"));
    this.btnResetFrame.setText(this.w("Clear Frame Key", "Back to original here"));
    this.btnResetNative.setText(this.w("Clear All Keys", "Remove all my corrections"));
    this.btnResetNative.setTooltip(tip("Delete every correction you made. The animation goes back to the original (or the loaded baseline). You can undo this."));
    this.btnModeNative.setText(this.w("Baseline only", "Original"));
    this.btnModeCorrected.setText(this.w("Corrected", "Full Strength"));
    this.btnModeBlended.setText(this.w("Blended", "Blended"));
    this.blendRangeBox.setText(this.w("Use fade range", "Blend Corrections In and Out"));
    this.btnModeNative.setTooltip(tip("Show the animation without your corrections, for comparison. Your corrections are not deleted. (Technical name: baseline only.)"));
    this.btnModeCorrected.setTooltip(tip("Show the animation with your corrections applied fully."));
    final boolean battleTimeline = this.clip != null && this.clip.isBattle();
    this.btnModeBlended.setTooltip(tip(battleTimeline
      ? "Preview the battle correction with its fade and strength. Fractional poses are interpolated from the loaded keys. The game samples native animation and applies its battle pose stages on each draw."
      : this.clip != null && this.rig.bindVersion == 3
      ? "Preview the field correction with its fade and strength. Root keys add visual displacement to the native animation. A grounded root key uses the model's rest floor. Scene scripts, production poses, and fractional samples can differ in the game."
      : "Show the animation with your corrections applied through their fade in/out and strength settings."));
    this.loopBox.setTooltip(tip(battleTimeline
      ? "Repeat the selected Studio range. Battle scripts select the playing clip, control its end and can interpolate from the last native key to the first."
      : "Repeat the selected Studio range."));
    this.nativeGhostBox.setText(this.w("Baseline Ghost", "Show original skeleton"));
    this.nativeGhostBox.setTooltip(tip("Draw the original (uncorrected) skeleton as a faint overlay so you can see how far your correction moved things. (Technical name: baseline ghost.)"));
    this.btnBakeGrips.setText(this.w("Bake Grips...", "Save grip adjustments to keyframes..."));
    this.btnBakeGrips.setTooltip(tip("Turn the two-handed grip you set up into ordinary keyframes across the chosen frames, so the game replays it. (Technical name: bake grips.) Needs a weapon and a two-hand grip mode."));
    this.btnExportCorr.setText(this.w("Export for the Game (Correction)...", "Export for the Game..."));
    this.btnExportCorr.setTooltip(tip("Write the file the game reads to replay your corrections (*.animcorr.json). It asks where to save and never replaces a file without asking. For imported characters and for field animations the game uses it only inside a built and activated package. (Technical name: export correction.) This is different from Save, which keeps your work so you can continue editing."));
    this.btnSaveAnim.setTooltip(tip("Save keeps your animation and all your corrections in the project file so you can continue later (Ctrl+S). The first time, use Save As to name it. It is NOT the file the game reads: use Export for the Game for that."));
    this.modeNodes.putIfAbsent("ik.targetLabel", this.ikTargetLabel);
    this.modeNodes.putIfAbsent("timeline.insertKey", this.btnInsertKey);
    this.modeNodes.putIfAbsent("quick.fk", this.btnModeFk);
    this.modeNodes.putIfAbsent("quick.ik", this.btnModeIk);
    this.modeNodes.putIfAbsent("timeline.showOriginal", this.btnModeNative);
    this.moveSectionLabel.setText(this.selected == WEAPON ? "Weapon position (cm)" : this.w("Pelvis position (cm)", "Character position (cm)"));
    this.modeNodes.putIfAbsent("weapon.snapPrimary", this.btnSnapPrimary);
    this.modeNodes.putIfAbsent("weapon.snapSecondary", this.btnSnapSecondary);
    this.modeNodes.putIfAbsent("pose.moveSection", this.moveSectionLabel);
    this.modeNodes.putIfAbsent("status", this.status);
    this.modeNodes.putIfAbsent("timeline.provenanceLabel", this.provenanceLabel);
    this.modeNodes.putIfAbsent("timeline.notice", this.noticeLabel);
    this.modeNodes.putIfAbsent("timeline.scopeEffect", this.scopeEffectLabel);
    this.ikTargetLabel.setText(this.w("IK Target (cm):", "Which hand or foot?"));
    this.ikIntroLabel.setText(this.w("Switch to 'IK — Move hands and feet' in the top bar (or below) to drag hands/feet.", "Choose 'Move hands and feet' in the top bar, pick which hand or foot below, then drag the arrows in the 3D view. The elbow or knee follows."));
    if(this.weapon != null) {
      this.btnSnapPrimary.setText(this.w("Snap RightHand", "Attach weapon to " + handWords(this.weapon.handJoint)));
      this.btnSnapSecondary.setText(this.w("Snap LeftHand", "Attach weapon to " + handWords(this.weapon.handJoint2)));
      this.btnSnapPrimary.setTooltip(tip("Move the weapon into this hand's grip. (Technical name: snap weapon to hand joint.)"));
      this.btnSnapSecondary.setTooltip(tip("Move the weapon into this hand's grip. (Technical name: snap weapon to hand joint.)"));
    }
    this.refreshLimbCells();
    this.refreshPartsList();
    this.refreshScopeCells();
    this.updateCapabilityState();
    this.updateScopeEffect();
    this.updateGuidePanel();
    this.updateTimelineUi();
    this.windowLayout.fitTimeline();
  }

  private static String handWords(final String joint) {
    return joint != null && joint.startsWith("Left") ? "left hand" : "right hand";
  }

  /** Limb names in the lists: hand or foot outside Advanced (the IK targets are the ends of the limbs), the technical names in Advanced. */
  private String limbWords(final StudioIK.Limb l) {
    if(this.mode == ExperienceMode.ADVANCED) {
      return l.label;
    }
    return switch(l) {
      case RIGHT_ARM -> "Right hand";
      case LEFT_ARM -> "Left hand";
      case RIGHT_LEG -> "Right foot";
      case LEFT_LEG -> "Left foot";
    };
  }

  private void refreshLimbCells() {
    for(final ComboBox<StudioIK.Limb> box : java.util.List.of(this.ikLimbBox, this.primaryHandBox, this.secondaryHandBox)) {
      box.setCellFactory(lv -> this.limbCell());
      box.setButtonCell(this.limbCell());
    }
  }

  private javafx.scene.control.ListCell<StudioIK.Limb> limbCell() {
    return new javafx.scene.control.ListCell<>() {
      
      protected void updateItem(final StudioIK.Limb item, final boolean empty) {
        super.updateItem(item, empty);
        this.setText(empty || item == null ? null : PoseStudioView.this.limbWords(item));
      }
    };
  }

  /** Test hook: the wording of a limb in the lists. */
  String limbLabel(final StudioIK.Limb l) {
    return this.limbWords(l);
  }

  private void refreshScopeCells() {
    this.scopeBox.setCellFactory(lv -> this.scopeCell());
    this.scopeBox.setButtonCell(this.scopeCell());
  }

  private javafx.scene.control.ListCell<StudioCorrectionLayer.Scope> scopeCell() {
    return new javafx.scene.control.ListCell<>() {
      @Override
      protected void updateItem(final StudioCorrectionLayer.Scope item, final boolean empty) {
        super.updateItem(item, empty);
        if(empty || item == null) {
          this.setText(null);
          this.setTooltip(null);
        } else {
          this.setText(PoseStudioView.this.mode.scopeLabel(item));
          this.setTooltip(tip(ExperienceMode.scopeEffect(item, PoseStudioView.this.regionBox.getValue() != null ? PoseStudioView.this.regionBox.getValue() : BodyRegion.FULL_BODY, null)));
        }
      }
    };
  }

  /** The 'what will a key change' line: always shows the active scope's effect, whichever mode is on. */
  private void updateScopeEffect() {
    final boolean show = this.clip != null && this.scopeBox.getValue() != null;
    this.scopeEffectLabel.setVisible(show);
    this.scopeEffectLabel.setManaged(show);
    if(show) {
      final String jn = this.selected >= 0 && this.selected < this.rig.jointCount ? this.rig.names[this.selected] : (this.selected == WEAPON ? "weapon" : null);
      this.scopeEffectLabel.setText("What a key will change. "
        + ExperienceMode.scopeEffect(this.scopeBox.getValue(), this.regionBox.getValue() != null ? this.regionBox.getValue() : BodyRegion.FULL_BODY, this.mode == ExperienceMode.ADVANCED ? jn : null));
    }
    this.updateGuidePanel();
  }

  /** The text shown for the active scope's effect (test hook). */
  String scopeEffectText() {
    return this.scopeEffectLabel.isVisible() ? this.scopeEffectLabel.getText() : "";
  }

  private void buildPartsList() {
    final String[][] parts = {
      {"Head", "Head"}, {"Neck", "Neck"}, {"Chest and back", "Spine", "Spine1", "Spine2", "Chest"}, {"Hips", "Hips"},
      {"Left upper arm", "LeftArm"}, {"Left forearm", "LeftForeArm"}, {"Left hand", "LeftHand"},
      {"Right upper arm", "RightArm"}, {"Right forearm", "RightForeArm"}, {"Right hand", "RightHand"},
      {"Left thigh", "LeftUpLeg"}, {"Left shin", "LeftLeg"}, {"Left foot", "LeftFoot"},
      {"Right thigh", "RightUpLeg"}, {"Right shin", "RightLeg"}, {"Right foot", "RightFoot"}
    };
    for(final String[] p : parts) {
      for(int k = 1; k < p.length; k++) {
        final int j = this.rig.indexOf(p[k]);
        if(j >= 0) {
          this.partsList.getItems().add(p[0]);
          this.partJoints.add(j);
          break;
        }
      }
    }
    if(this.weapon != null) {
      this.partsList.getItems().add("Weapon");
      this.partJoints.add(WEAPON);
    }
    this.partsList.setMinWidth(0);
    this.partsList.setTooltip(tip("Click a body part to select it, then rotate it with the sliders or the rings in the 3D view. You can also click the part in the 3D view."));
    this.partsList.getSelectionModel().selectedIndexProperty().addListener((o, a, b) -> {
      if(!this.partsSync && b != null && b.intValue() >= 0 && b.intValue() < this.partJoints.size() && this.partJoints.get(b.intValue()) != this.selected) {
        this.select(this.partJoints.get(b.intValue()));
      }
    });
  }

  private void syncPartsList(final int joint) {
    this.partsSync = true;
    try {
      final int i = this.partJoints.indexOf(joint);
      if(i >= 0) {
        this.partsList.getSelectionModel().select(i);
      } else {
        this.partsList.getSelectionModel().clearSelection();
      }
    } finally {
      this.partsSync = false;
    }
  }

  // ---- guided tasks: they reveal or select existing tools and say what will change; they add no algorithm

  public enum GuidedTask {
    POSTURE("Correct body posture", "Pick a body part and rotate its joints."),
    HAND_FOOT("Reposition a hand or foot", "Drag a hand or foot; the elbow or knee follows."),
    WEAPON_PLACEMENT("Correct weapon placement", "Move and turn the weapon."),
    WEAPON_GRIP("Correct weapon grip", "Set where each hand holds the weapon."),
    MOVE_CHARACTER("Move the whole character", "Shift the entire character without changing the pose."),
    ANIMATION_SEGMENT("Correct an animation segment", "Fix several frames of a loaded animation."),
    FOOT_PLACEMENT("Fix foot placement", "Keep a foot (or hand) planted while you move the body.");

    public final String label;
    public final String tooltip;

    GuidedTask(final String label, final String tooltip) {
      this.label = label;
      this.tooltip = tooltip;
    }
  }

  /** Null when the task works for the loaded character and animation, otherwise the plain-English reason it is unavailable. */
  public String guidedTaskUnavailable(final GuidedTask t) {
    final ReplaySupport rs = this.replaySupport();
    final String note = rs.note().isEmpty() ? "The game cannot replay this for the loaded animation." : rs.note();
    return switch(t) {
      case POSTURE -> rs.joints() ? null : note;
      case HAND_FOOT -> !this.ikSupported() ? "This character has no arm or leg chains for moving hands and feet." : (rs.joints() ? null : note);
      case WEAPON_PLACEMENT -> this.weapon == null ? "This character has no weapon loaded." : (rs.weapon() ? null : note);
      case WEAPON_GRIP -> this.weapon == null ? "This character has no weapon loaded." : (!this.ikSupported() ? "This character has no arm chains for a grip." : (rs.weapon() ? null : note));
      case MOVE_CHARACTER -> rs.root() ? null : note;
      case FOOT_PLACEMENT -> !this.ikSupported() || (this.ik.chain(StudioIK.Limb.LEFT_LEG) == null && this.ik.chain(StudioIK.Limb.RIGHT_LEG) == null) ? "This character has no leg chains for planting a foot." : (rs.joints() ? null : note);
      case ANIMATION_SEGMENT -> this.clip == null ? "Open an animation first (Load Animation)." : (rs.joints() ? null : note);
    };
  }

  private void showScopeVisibly(final StudioCorrectionLayer.Scope scope, final BodyRegion region) {
    this.scopeBox.setValue(scope);
    if(region != null) {
      this.regionBox.setValue(region);
    }
  }

  /**
   * Starts a guided task: selects the existing tool, shows the correction scope it uses and says what a saved key will change. Returns the guidance text, or the reason it is unavailable. Nothing is
   * saved and no key is created; the scope shown is the scope that is active. May raise the view level to Intermediate when the task needs controls that level shows (and says so).
   */
  public String startGuidedTask(final GuidedTask t) {
    final String why = this.guidedTaskUnavailable(t);
    if(why != null) {
      this.say("Not available: " + t.label + ". " + why);
      this.notice("Not available: " + t.label + ". " + why);
      return why;
    }
    final StringBuilder note = new StringBuilder();
    final String steps;
    switch(t) {
      case POSTURE -> {
        this.setIkMode(false);
        this.selectInspectorTab(InspectorTab.POSE);
        if(this.clip != null) {
          this.showScopeVisibly(StudioCorrectionLayer.Scope.SELECTED_JOINTS, null);
        }
        steps = "1) Click a body part in the list or the 3D view. 2) Rotate it with the sliders or the coloured rings. 3) " + (this.clip != null ? "Press Add correction (K) to save it at this frame." : "Press Save to keep the pose.");
      }
      case HAND_FOOT -> {
        this.setIkMode(true);
        this.selectInspectorTab(InspectorTab.IK);
        if(this.clip != null) {
          this.showScopeVisibly(StudioCorrectionLayer.Scope.SELECTED_JOINTS, null);
        }
        steps = "1) Pick the arm or leg (Hands & feet tab). 2) Drag the arrows on the hand or foot. A warning shows if it is out of reach. 3) " + (this.clip != null ? "Press Add correction (K)." : "Press Save.");
      }
      case WEAPON_PLACEMENT -> {
        this.setIkMode(false);
        this.select(WEAPON);
        this.selectInspectorTab(InspectorTab.WEAPON);
        if(this.clip != null) {
          this.showScopeVisibly(StudioCorrectionLayer.Scope.WEAPON_ONLY, null);
        }
        steps = "1) The weapon is selected. 2) Drag its arrows and rings, or use Snap to a hand. 3) " + (this.clip != null ? "Press Add correction (K)." : "Press Save.");
      }
      case WEAPON_GRIP -> {
        if(this.mode == ExperienceMode.BEGINNER) {
          this.setExperienceMode(ExperienceMode.INTERMEDIATE);
          note.append(" (View switched to Intermediate to show the grip controls; your work is unchanged.)");
        }
        this.setIkMode(false);
        this.selectInspectorTab(InspectorTab.WEAPON);
        if(this.clip != null) {
          this.showScopeVisibly(StudioCorrectionLayer.Scope.BODY_AND_WEAPON, null);
        }
        steps = "1) Choose a two-hand grip under 'Constraint'. 2) Capture 1st and 2nd hand while the weapon is where you want it. 3) " + (this.clip != null ? "Use 'Save grip adjustments to keyframes' for the frames you want." : "Press Save.");
      }
      case MOVE_CHARACTER -> {
        this.select(-1);
        this.selectInspectorTab(InspectorTab.POSE);
        if(this.clip != null) {
          if(this.clip.isBattle()) {
            this.showScopeVisibly(StudioCorrectionLayer.Scope.ROOT_TRANSLATION_ONLY, null);
          } else {
            this.showScopeVisibly(StudioCorrectionLayer.Scope.SELECTED_REGION, BodyRegion.HIPS_ROOT);
          }
        }
        steps = "1) With no body part selected, use the Left/right, Up/down and Forward/back sliders. 2) " + (this.clip != null ? "Press Add correction (K) at each frame." : "Press Save.");
      }
      case FOOT_PLACEMENT -> {
        this.setIkMode(true);
        this.selectInspectorTab(InspectorTab.IK);
        this.selectIkLimb(this.ik.chain(StudioIK.Limb.LEFT_LEG) != null ? StudioIK.Limb.LEFT_LEG : StudioIK.Limb.RIGHT_LEG);
        if(this.clip != null) {
          this.showScopeVisibly(StudioCorrectionLayer.Scope.SELECTED_JOINTS, null);
        }
        steps = "1) Pick the foot under \"Which hand or foot?\". 2) With the foot where it should stay, press Plant Foot. 3) Move the character (Character position sliders) or bend the body: the foot stays put and the knee bends. The foot turns orange if it cannot reach; nothing is stretched. 4) " + (this.clip != null ? "Press Add correction (K) at each frame that needs it; for many frames use Keys > Apply Contacts to Keyframes (Intermediate view)." : "Press Save.") + " Release Foot lets it move again.";
      }
      case ANIMATION_SEGMENT -> {
        if(this.mode == ExperienceMode.BEGINNER) {
          this.setExperienceMode(ExperienceMode.INTERMEDIATE);
          note.append(" (View switched to Intermediate to show range and multi-key tools; your work is unchanged.)");
        }
        this.setTimelineCollapsed(false, true);
        this.btnTimelineMore.setSelected(true);
        this.applyExperienceMode();
        steps = "1) Set the playback Range to the segment (More timeline options). 2) Step through it, fix the pose and press Add correction (K) on the frames that need it. 3) Compare with Original / Corrected. Use the Keys menu to select, copy or move several keys.";
      }
      default -> steps = "";
    }
    this.activeTask = t;
    this.guideTitle.setText(t.label);
    this.guideDesc.setText(t.tooltip);
    this.guideSteps.setText(steps + note);
    this.updateScopeEffect();
    this.updateGuidePanel();
    this.say(t.label + " started.");
    return t.label + ": " + steps + note;
  }

  private javafx.scene.control.MenuButton buildGuideMenuButton() {
    final javafx.scene.control.MenuButton mb = new javafx.scene.control.MenuButton("What do you want to fix?");
    mb.setTooltip(tip("Pick a common job and the editor selects the right tools and shows what will change. It only opens existing controls; nothing is saved until you press Add correction or Save."));
    final java.util.Map<GuidedTask, javafx.scene.control.CustomMenuItem> items = new java.util.EnumMap<>(GuidedTask.class);
    for(final GuidedTask t : GuidedTask.values()) {
      final Label l = new Label(t.label);
      Tooltip.install(l, tip(t.tooltip));
      final javafx.scene.control.CustomMenuItem mi = new javafx.scene.control.CustomMenuItem(l, true);
      mi.setOnAction(e -> this.startGuidedTask(t));
      items.put(t, mi);
      mb.getItems().add(mi);
    }
    mb.setOnShowing(e -> {
      for(final var en : items.entrySet()) {
        final String why = this.guidedTaskUnavailable(en.getKey());
        en.getValue().setDisable(why != null);
        if(en.getValue().getContent() instanceof Label lab) {
          Tooltip.install(lab, tip(why != null ? "Not available: " + why : en.getKey().tooltip));
        }
      }
    });
    this.modeNodes.put("quick.guide", mb);
    return mb;
  }

  // ---- help

  /** The help topic for where the user is working (F1). */
  String contextHelpTopic() {
    return switch(this.selectedInspectorTab()) {
      case IK -> this.activeTask == GuidedTask.FOOT_PLACEMENT || this.contacts.anyLocked() ? "contacts" : "hands-feet";
      case WEAPON -> "weapon";
      case BATTLE -> "character-library";
      case DISPLAY -> "compare";
      case LIVE_GAME -> "live-game";
      case IMPORTED -> "imported-character-authoring";
      case DIAGNOSTICS, PACKAGE -> "technical";
      case POSE -> this.clip != null ? "timeline" : "rotate-joints";
    };
  }

  /** The plain text of a help topic (test hook). */
  String helpTopicText(final String id) {
    return this.editorHelp.helpTopicText(id);
  }

  Path manualFile() {
    return this.editorHelp.manualFile();
  }

  void openHelpTopic(final String id) {
    this.editorHelp.openHelpTopic(id);
  }

  void setHelpOpenerForTest(final java.util.function.Consumer<String> opener) {
    this.editorHelp.setHelpOpenerForTest(opener);
  }

  void setManualOpenerForTest(final java.util.function.Consumer<Path> opener) {
    this.editorHelp.setManualOpenerForTest(opener);
  }

  /** The menu item with this label (test hook; walks the menu bar). */
  MenuItem findMenuItem(final String label) {
    final java.util.ArrayDeque<MenuItem> todo = new java.util.ArrayDeque<>();
    if(this.menuBar != null) {
      todo.addAll(this.menuBar.getMenus());
    }
    while(!todo.isEmpty()) {
      final MenuItem mi = todo.poll();
      if(label.equals(mi.getText())) {
        return mi;
      }
      if(mi instanceof Menu m) {
        todo.addAll(m.getItems());
      }
    }
    return null;
  }

  private javafx.scene.control.MenuButton buildHelpMenuButton() {
    final javafx.scene.control.MenuButton button = this.editorHelp.buildHelpMenuButton();
    this.modeNodes.put("quick.help", button);
    return button;
  }

  static Tooltip tip(final String text) {
    final Tooltip t = new Tooltip(text);
    t.setWrapText(true);
    t.setMaxWidth(380);
    t.setShowDelay(Duration.millis(350));
    t.setShowDuration(Duration.seconds(40));
    return t;
  }

  /** An alert whose text wraps and whose window can grow, so long explanations are never cut off. */
  static Alert mkAlert(final Alert.AlertType type, final String message, final ButtonType... buttons) {
    final Alert a = new Alert(type, message, buttons);
    a.setResizable(true);
    a.getDialogPane().setMinHeight(javafx.scene.layout.Region.USE_PREF_SIZE);
    a.getDialogPane().setMinWidth(440);
    return a;
  }

  /** The animation's name in plain words when it can be read reliably from the clip file name (e.g. "double-slash-16.anim.json" -> "Double slash (slot 16)"); the file name and slot stay in the technical details. */
  String friendlyClipName() {
    if(this.clip == null) {
      return "";
    }
    if(this.clip.isBattle() && this.clip.additionId != null && !this.clip.additionId.isBlank()) {
      // reliable metadata first: the clip's own addition id (albert_harpoon -> Harpoon); the id stays in the Advanced details
      String id = this.clip.additionId;
      final String prefix = this.clip.character + "_";
      if(id.startsWith(prefix) && id.length() > prefix.length()) {
        id = id.substring(prefix.length());
      }
      final String words = id.replace('_', ' ').replace('-', ' ').trim();
      if(!words.isEmpty()) {
        return Character.toUpperCase(words.charAt(0)) + words.substring(1);
      }
    }
    String base = this.clipFile != null ? this.clipFile.getFileName().toString() : "";
    for(final String suffix : new String[] {".json", ".anim", ".production", ".working"}) {
      while(base.endsWith(suffix)) {
        base = base.substring(0, base.length() - suffix.length());
      }
    }
    final java.util.regex.Matcher m = java.util.regex.Pattern.compile("^([A-Za-z][A-Za-z\\- ]*?)-(\\d+)$").matcher(base);
    if(this.clip.isBattle() && m.matches()) {
      final String words = m.group(1).replace('-', ' ').trim();
      return Character.toUpperCase(words.charAt(0)) + words.substring(1) + " (slot " + m.group(2) + ")";
    }
    if(!this.clip.isBattle() && this.clip.slot >= 0) {
      return "Field animation (slot " + this.clip.slot + (this.clip.cut >= 0 ? ", cut " + this.clip.cut : "") + ")";
    }
    return this.clip.isBattle() ? "Battle animation" + (this.clip.slot >= 0 ? " (slot " + this.clip.slot + ")" : "") : "Animation";
  }

  // ---- Phase 9.1 refinement: what the game can actually replay, the inspector guide panel

  ReplaySupport replaySupport() {
    return ReplaySupport.of(this.rig, this.clip, this.weapon);
  }

  /**
   * Outside Advanced, a key whose scope would include something the game does not replay for this character (weapon of a bow, whole-character position of a bow or of Dart's older body, anything for Dart's
   * older body) is refused with the reason, so the simpler views cannot author it by accident. Null when the key is fine. Advanced keeps the full existing behaviour.
   */
  String authoringBlocked() {
    // the shared gate for K, Auto Key, pose import and live-capture import
    if(this.clip != null && this.unverifiedDraftHere()) {
      return UNVERIFIED_DRAFT_MESSAGE;
    }
    if(this.clip == null || this.mode == ExperienceMode.ADVANCED || this.scopeBox.getValue() == null) {
      return null;
    }
    if(this.rig.imported) {
      final StudioCorrectionLayer.Scope scope = this.scopeBox.getValue();
      final BodyRegion region = this.regionBox.getValue() != null ? this.regionBox.getValue() : BodyRegion.FULL_BODY;
      final boolean needsWeapon = switch(scope) {
        case WEAPON_ONLY, BODY_AND_WEAPON -> true;
        case SELECTED_JOINTS -> this.selected == WEAPON;
        case SELECTED_REGION -> region == BodyRegion.WEAPON_POS || region == BodyRegion.WEAPON_ROT;
        default -> false;
      };
      if(needsWeapon && this.weapon == null) {
        return "Key refused: no weapon is loaded for this imported character.";
      }
      return null;
    }
    final ReplaySupport rs = this.replaySupport();
    final String problem = rs.scopeProblem(this.scopeBox.getValue(), this.regionBox.getValue() != null ? this.regionBox.getValue() : BodyRegion.FULL_BODY, this.selected == WEAPON);
    return problem == null ? null : "Key refused: " + problem + (rs.note().isEmpty() ? "." : ". " + rs.note());
  }

  /** Battle keys never carry the floor lock (the game rejects it); in the simpler views a key is always saved without it. */
  private void normaliseBattleKey(final StudioCorrectionLayer.CorrectiveKeyframe kf) {
    if(this.clip != null && this.clip.isBattle() && this.mode != ExperienceMode.ADVANCED && kf.pose.ground) {
      kf.pose.ground = false;
      this.notice("Floor lock is not used for battle animations: the correction was saved without it.");
    }
  }

  /** Capability state that depends on the loaded animation and the selection: floor lock hidden for battle animations outside Advanced, whole-character sliders off where the game would ignore them, the replay note. */
  void updateCapabilityState() {
    final ReplaySupport rs = this.replaySupport();
    final boolean nonAdv = this.mode != ExperienceMode.ADVANCED;
    final boolean battle = this.clip != null && this.clip.isBattle();
    this.modeNodes.putIfAbsent("pose.floorLock", this.groundBox);
    showNode(this.groundBox, !(nonAdv && battle));
    final boolean rootBlocked = nonAdv && battle && !this.rig.imported && !rs.root() && this.selected != WEAPON;
    for(int k = 0; k < 3; k++) {
      if(this.moveSliders[k] != null) {
        this.moveSliders[k].setDisable(rootBlocked);
      }
      if(this.moveSpinners[k] != null) {
        this.moveSpinners[k].setDisable(rootBlocked);
      }
    }
    final String correctionProblem = this.clip == null || !rs.joints() ? null : ReplaySupport.correctionProblem(this.rig, this.clip, this.weapon);
    final String replayMessage = correctionProblem == null ? rs.note() : "Game correction export and live preview are unavailable. " + correctionProblem;
    this.replayNote.setText(replayMessage);
    showNode(this.replayNote, this.clip != null && !replayMessage.isEmpty());
    this.updateGuidePanel();
  }

  /** The Weapon entry of the Beginner body-part list only when the game can replay weapon corrections for the loaded animation. */
  private void refreshPartsList() {
    final boolean want = this.weapon != null && (this.clip == null || this.replaySupport().weapon());
    final int wi = this.partJoints.indexOf(WEAPON);
    this.partsSync = true;
    try {
      if(want && wi < 0) {
        this.partsList.getItems().add("Weapon");
        this.partJoints.add(WEAPON);
      } else if(!want && wi >= 0) {
        this.partsList.getItems().remove(wi);
        this.partJoints.remove(wi);
      }
    } finally {
      this.partsSync = false;
    }
  }

  private void buildGuidePanel() {
    for(final Label l : java.util.List.of(this.guideHint, this.guideTitle, this.guideDesc, this.guideSteps, this.guideScope, this.replayNote)) {
      l.setWrapText(true);
      l.setMinHeight(javafx.scene.layout.Region.USE_PREF_SIZE);
    }
    this.guideTitle.setStyle("-fx-font-weight: bold; -fx-font-size: 13px;");
    this.guideDesc.setStyle("-fx-text-fill: #3d4a5a;");
    this.guideSteps.setStyle("-fx-font-size: 12px;");
    this.guideScope.setStyle("-fx-text-fill: #9a1fb4; -fx-font-size: 12px;");
    this.replayNote.setStyle("-fx-text-fill: #8a4b00; -fx-font-weight: bold; -fx-font-size: 12px;");
    this.guideHint.setText("Not sure where to start? Open \"What do you want to fix?\" in the top bar.");
    this.guideHint.setTooltip(tip("Pick a common job there and the editor selects the right tools and shows what will change."));
    this.replayNote.setTooltip(tip("What the game can and cannot replay for the loaded character and animation. Editing and previewing still work."));
    this.btnGuideClose.setTooltip(tip("Hide this guide. Nothing is changed or undone."));
    this.btnGuideClose.setOnAction(e -> {
      this.activeTask = null;
      this.updateGuidePanel();
    });
    this.guideScope.textProperty().bind(this.scopeEffectLabel.textProperty());
    this.guideBox.setPadding(new Insets(8));
    this.guideBox.setStyle("-fx-background-color: #eaf3ff; -fx-border-color: #b7cfe8; -fx-border-radius: 3;");
    this.guideBox.getChildren().addAll(this.replayNote, this.guideHint, this.guideTitle, this.guideDesc, this.guideSteps, this.guideScope, this.btnGuideClose);
    this.modeNodes.put("guide.panel", this.guideBox);
    this.modeNodes.put("guide.title", this.guideTitle);
    this.modeNodes.put("guide.steps", this.guideSteps);
    this.modeNodes.put("guide.hint", this.guideHint);
    this.modeNodes.put("guide.replayNote", this.replayNote);
    showNode(this.replayNote, false);
    this.updateGuidePanel();
  }

  /** The short instructions for the active guided task, shown at the top of the inspector (the task's own description and steps, and the scope line). */
  void updateGuidePanel() {
    final boolean active = this.activeTask != null;
    showNode(this.guideHint, !active && this.mode == ExperienceMode.BEGINNER);
    showNode(this.guideTitle, active);
    showNode(this.guideDesc, active);
    showNode(this.guideSteps, active);
    showNode(this.guideScope, active && this.scopeEffectLabel.isVisible());
    showNode(this.btnGuideClose, active);
    showNode(this.guideBox, active || (this.selectedInspectorTab() != InspectorTab.DIAGNOSTICS
      && (this.guideHint.isVisible() || this.replayNote.isVisible())));
  }

  GuidedTask activeGuidedTask() {
    return this.activeTask;
  }

  /** Wraps every instructional or status label that sits directly in a vertical box, so long text breaks onto lines instead of being cut off. */
  private static void wrapLabels(final javafx.scene.Parent p) {
    for(final javafx.scene.Node n : p.getChildrenUnmodifiable()) {
      if(n instanceof Label l && p instanceof VBox) {
        l.setWrapText(true);
        l.setMinHeight(javafx.scene.layout.Region.USE_PREF_SIZE);
      }
      if(n instanceof javafx.scene.Parent c) {
        wrapLabels(c);
      }
    }
  }

  // ---- test and inspection hooks for the experience modes

  /** Everything an experience-mode switch must not change, as one string: pose, corrective keys and blend settings, selection, playhead, scope and region, switches, weapon constraint, undo/redo depth. */
  String editingFingerprint() {
    final StringBuilder sb = new StringBuilder();
    sb.append(java.util.Arrays.deepToString(this.pose.euler)).append(java.util.Arrays.toString(this.pose.rootOffset)).append(java.util.Arrays.toString(this.pose.weaponPos)).append(java.util.Arrays.toString(this.pose.weaponEuler)).append(this.pose.ground).append('\n');
    for(final var k : this.correctionLayer.keyframes) {
      sb.append(k.keyPos).append(java.util.Arrays.toString(k.activeJoints)).append(k.hasRootOffset).append(k.hasWeaponPos).append(k.hasWeaponRot).append(k.weaponAttachMode)
        .append(java.util.Arrays.deepToString(k.pose.euler)).append(java.util.Arrays.toString(k.pose.rootOffset)).append(java.util.Arrays.toString(k.pose.weaponPos)).append(java.util.Arrays.toString(k.handRelPos)).append('\n');
    }
    final StudioCorrectionLayer l = this.correctionLayer;
    sb.append(l.blendInStart).append(l.blendInEnd).append(l.blendOutStart).append(l.blendOutEnd).append(l.strength).append(l.easing).append(l.holdPose).append(l.blendRangeEnabled).append('\n');
    sb.append(this.selectedKeys).append(this.playheadKeyPos).append(this.scopeBox.getValue()).append(this.regionBox.getValue()).append(this.weaponModeBox.getValue()).append(this.previewMode).append(this.ikMode).append(this.selected).append('\n');
    sb.append(this.limits.isSelected()).append(this.mirror.isSelected()).append(this.autoKeyBox.isSelected()).append(this.groundBox.isSelected()).append(this.nativeGhostBox.isSelected()).append(this.loopBox.isSelected()).append(this.timelineTrack.zoom().getValue()).append('\n');
    sb.append(this.contactsFingerprint()).append('\n');
    sb.append(this.weaponConstraint.mode).append(this.weaponConstraint.primary.locked).append(this.weaponConstraint.secondary.locked).append(this.weaponConstraint.primary.maintainOrientation).append('\n');
    sb.append(this.undo.size()).append('/').append(this.redo.size()).append('/').append(this.unsavedFrameEdits);
    return sb.toString();
  }

  java.util.List<String> visibleTabTitles() {
    final java.util.List<String> out = new java.util.ArrayList<>();
    for(final Tab t : this.inspectorTabs.getTabs()) {
      out.add(t.getText());
    }
    return out;
  }

  /** The current text of a named control (buttons, check boxes, toggles); null for unknown names. */
  String labelOf(final String name) {
    this.modeNodes.putIfAbsent("timeline.insertKey", this.btnInsertKey);
    this.modeNodes.putIfAbsent("quick.fk", this.btnModeFk);
    this.modeNodes.putIfAbsent("quick.ik", this.btnModeIk);
    this.modeNodes.putIfAbsent("timeline.showOriginal", this.btnModeNative);
    final javafx.scene.Node n = this.modeNodes.get(name);
    if(n instanceof javafx.scene.control.Labeled lab) {
      return lab.getText();
    }
    return null;
  }

  String timeLabelText() {
    return this.timeLabel.getText();
  }

  boolean wrapsText(final String name) {
    return this.modeNodes.get(name) instanceof Label l && l.isWrapText();
  }

  /** Labels sitting directly in a vertical box of an inspector tab that would cut long text off (should be empty). */
  java.util.List<String> unwrappedInspectorLabels() {
    final java.util.List<String> out = new java.util.ArrayList<>();
    for(final Tab t : this.inspectorTabList.values()) {
      if(t.getContent() instanceof ScrollPane sp && sp.getContent() instanceof javafx.scene.Parent p) {
        collectUnwrapped(p, out);
      }
    }
    return out;
  }

  private static void collectUnwrapped(final javafx.scene.Parent p, final java.util.List<String> out) {
    for(final javafx.scene.Node n : p.getChildrenUnmodifiable()) {
      if(n instanceof Label l && p instanceof VBox && !l.isWrapText()) {
        out.add(l.getText());
      }
      if(n instanceof javafx.scene.Parent c) {
        collectUnwrapped(c, out);
      }
    }
  }

  String labelOfText(final String name) {
    return this.modeNodes.get(name) instanceof Label l ? l.getText() : "";
  }

  String statusText() {
    return this.status.getText();
  }

  java.util.List<String> partsListItems() {
    return new java.util.ArrayList<>(this.partsList.getItems());
  }

  void closeGuideForTest() {
    this.btnGuideClose.fire();
  }

  void selectInspectorTabForTest(final int index) {
    this.selectInspectorTab(InspectorTab.values()[index]);
  }

  StudioCorrectionLayer.Scope currentScope() {
    return this.scopeBox.getValue();
  }

  void setTimelineMoreOptions(final boolean on) {
    this.btnTimelineMore.setSelected(on);
    this.applyExperienceMode();
  }

  /** A large, high-contrast banner above the timeline for an action that did nothing (refusals), so it is not missed in the small status line. Fades after a few seconds. */
  void notice(final String text) {
    this.noticeLabel.setText("⚠  " + text);
    this.noticeLabel.setStyle("-fx-font-size: 15px; -fx-font-weight: bold; -fx-text-fill: #1f2329; -fx-background-color: #ffd166; -fx-padding: 4 10 4 10; -fx-background-radius: 4;");
    this.noticeLabel.setManaged(true);
    this.noticeLabel.setVisible(true);
    this.noticeTimer.playFromStart();
  }

  /** Test hook: the Anatomical limits switch (on by default; range adjustments hold values at the limits while it is on). */
  public void setAnatomicalLimits(final boolean on) {
    this.limits.setSelected(on);
  }

  /** Sets a joint's Euler angles (limits applied when enabled), mirrors if asked, and schedules the redraw and autosave. */
  public void setEuler(final int j, final float x, final float y, final float z) {
    this.recordUndo();
    this.applyEuler(j, new float[] {x, y, z});
  }

  private void applyEuler(final int j, final float[] value) {
    float[] e = value;
    if(this.limits.isSelected()) {
      e = this.rig.clamp(j, e);
    }
    this.pose.euler[j] = e.clone();
    if(this.mirror.isSelected() && this.rig.mirrorOf[j] >= 0 && this.rig.mirrorOf[j] != j) {
      final int k = this.rig.mirrorOf[j];
      float[] m = this.rig.mirrored(j, e);
      if(this.limits.isSelected()) {
        m = this.rig.clamp(k, m);
      }
      this.pose.euler[k] = m;
    }
    // one edit, judged once: the hand-driven solve is part of it
    if(this.weaponConstraint.mode == StudioWeaponConstraint.Mode.TWO_HAND_HAND_DRIVEN && this.weapon != null) {
      this.solveWeaponConstraint();
    } else {
      this.markDirty();
    }
    this.autosave.playFromStart();
    if(j == this.selected) {
      this.refreshControls();
    }
  }

  private void recordUndo() {
    final long now = System.nanoTime();
    if(now - this.lastEditNanos > 400_000_000L) { // one undo step per gesture, not per mouse event
      this.pushGesture();
      if(this.undo.size() > 200) {
        this.undo.removeLast();
      }
    }
    this.lastEditNanos = now;
    if(this.clip != null) {
      this.autosave.playFromStart();
    }
  }

  private EditorSnapshot editorSnapshot() {
    return new EditorSnapshot(this.pose.copy(), this.correctionLayer.copy(), this.weaponConstraint.copy(), this.contacts.copy(),
      this.unsavedFrameEdits, this.playheadKeyPos, this.retainedDraft,
      this.clip == null ? null : this.basis(), (java.util.BitSet)this.touched.clone(), this.previewMode);
  }

  private void pushGesture() {
    this.pendingGesture = this.editorSnapshot();
    this.pendingRedo = new java.util.ArrayList<>(this.redo);
    this.undo.push(this.pendingGesture);
    this.redo.clear();
  }

  private void forceUndoPoint() {
    this.pushGesture();
    this.lastEditNanos = 0;
    if(this.clip != null) {
      this.autosave.playFromStart();
    }
  }

  public void undo() {
    if(!this.undo.isEmpty()) {
      this.redo.push(this.editorSnapshot());
      this.restoreEditorSnapshot(this.undo.pop(), "Undo");
    }
  }

  public void redo() {
    if(!this.redo.isEmpty()) {
      this.undo.push(this.editorSnapshot());
      this.restoreEditorSnapshot(this.redo.pop(), "Redo");
    }
  }

  private void restoreEditorSnapshot(final EditorSnapshot snap, final String action) {
    this.pose.set(snap.pose());
    this.correctionLayer.set(snap.layer());
    this.weaponConstraint.set(snap.constraint());
    this.contacts.set(snap.contacts());
    this.captureActiveHandRelative();
    this.unsavedFrameEdits = snap.frameEdited();
    this.retainedDraft = snap.retainedDraft();
    final boolean samePlayhead = snap.playhead() == this.playheadKeyPos;
    if(snap.frameEdited()) {
      this.playheadKeyPos = snap.playhead();
    }
    this.basis = snap.basis();
    this.touched = (java.util.BitSet)snap.touched().clone();
    this.pendingGesture = null;
    this.shownPose = this.pose.copy();
    this.dirty = true;
    this.lastEditNanos = 0;
    // a pose captured under another preview or position is not what this view shows: redraw it (a draft is kept by the redraw)
    if(this.clip != null && (snap.previewMode() != this.previewMode || !snap.frameEdited() && !samePlayhead)) {
      this.applyPlayheadPose();
    }
    this.refreshBlendControls();
    this.refreshControls();
    this.updateTimelineUi();
    this.autosave.playFromStart();
    this.say(action);
  }

  private void afterBulkChange(final String what) {
    this.editRefused = false;
    this.markDirty();
    this.refreshControls();
    this.autosave.playFromStart();
    if(!this.editRefused) {
      this.say(what);
    }
  }

  /** Applies a verified Stage 2 auto-fix plan as a single undoable command on the active correction layer. */
  boolean applyAutoFixPlan(final StudioAutoFix.AutoFixPlan plan) {
    if(plan == null || !plan.hasFixes() || this.clip == null) {
      return false;
    }
    if(!AnalysisFingerprint.layer(this.correctionLayer).equals(plan.authoredLayerIdentity())) {
      return false;
    }
    this.forceUndoPoint();
    if(!StudioAutoFix.applyPlan(this.correctionLayer, plan)) {
      this.undo.pop();
      return false;
    }
    this.applyPlayheadPose();
    this.refreshBlendControls();
    this.refreshControls();
    this.updateTimelineUi();
    this.autosave.playFromStart();
    this.say("Applied " + plan.edits().size() + " safe fix" + (plan.edits().size() == 1 ? "" : "es"));
    return true;
  }

  public void resetAll() {
    this.forceUndoPoint();
    if(this.clip != null) {
      this.pose.set(this.nativeSamplePose);
      this.captureActiveHandRelative();
      this.afterBulkChange("Reset frame to native animation");
    } else {
      this.pose.set(new StudioPose(this.rig.jointCount));
      this.captureActiveHandRelative();
      this.afterBulkChange("Reset all joints to the rest pose");
    }
  }

  public void resetSelected() {
    if(this.selected == WEAPON) {
      this.forceUndoPoint();
      if(this.clip != null) {
        this.pose.weaponEuler = this.nativeSamplePose.weaponEuler.clone();
        this.pose.weaponPos = this.nativeSamplePose.weaponPos.clone();
        this.pose.weaponVisible = this.nativeSamplePose.weaponVisible;
        this.captureActiveHandRelative();
        this.afterBulkChange("Weapon reset to native animation");
      } else {
        this.pose.weaponEuler = new float[3];
        this.pose.weaponPos = new float[3];
        this.captureActiveHandRelative();
        this.afterBulkChange("Weapon reset");
      }
      return;
    }
    if(this.selected < 0) {
      return;
    }
    this.forceUndoPoint();
    final float[] target = this.clip != null ? this.nativeSamplePose.euler[this.selected].clone() : new float[3];
    this.pose.euler[this.selected] = target;
    if(this.mirror.isSelected() && this.rig.mirrorOf[this.selected] >= 0) {
      final int m = this.rig.mirrorOf[this.selected];
      this.pose.euler[m] = this.clip != null ? this.nativeSamplePose.euler[m].clone() : new float[3];
    }
    this.afterBulkChange("Reset " + this.rig.names[this.selected]);
  }

  // ---- ring (gizmo) dragging

  /** Mouse ray in the rig's source frame: {origin, direction}. */
  public Vector3f[] rayFor(final double px, final double py) {
    final Vector3f[] basis = this.viewportCamera.cameraBasis(); // right, up, forward (source frame)
    final Vector3f eye = this.viewportCamera.eyeSource();
    final double w = this.sub.getWidth();
    final double h = this.sub.getHeight();
    final double tan = Math.tan(Math.toRadians(this.viewportCamera.camera().getFieldOfView()) / 2);
    final double sx = (px - w / 2) / (h / 2) * tan;
    final double sy = (py - h / 2) / (h / 2) * tan;
    final Vector3f dir = new Vector3f(basis[2]).add(new Vector3f(basis[0]).mul((float)sx)).add(new Vector3f(basis[1]).mul((float)-sy)).normalize();
    return new Vector3f[] {eye, dir};
  }

  private Vector3f hitPlane(final double px, final double py) {
    final Vector3f[] ray = this.rayFor(px, py);
    final float denom = ray[1].dot(this.dragNormal);
    if(Math.abs(denom) < 0.08f) { // ring seen almost edge-on: the drag would jump, so hold still (turn the view to a better angle)
      return null;
    }
    final float t = new Vector3f(this.dragCenter).sub(ray[0]).dot(this.dragNormal) / denom;
    final float maxT = Math.max(20f, 10f * this.viewportCamera.distance() / 100f);
    if(!Float.isFinite(t) || t <= 0.05f || t > maxT) {
      return null;
    }
    return new Vector3f(ray[0]).fma(t, ray[1]);
  }

  /** Starts a drag of ring {@code axis} at the given pixel position in the viewport. */
  public void beginRingDrag(final int axis, final double px, final double py) {
    if(this.selected < 0 && !(this.selected == WEAPON && this.weapon != null)) {
      return;
    }
    this.dragAxis = axis;
    this.dragNormal = this.ringAxis(axis);
    if(this.selected == WEAPON) {
      this.dragCenter = new Vector3f(this.pose.weaponPos[0], this.pose.weaponPos[1], this.pose.weaponPos[2]);
      this.dragEuler = this.pose.weaponEuler.clone();
      this.dragParent = new Matrix3f();
    } else {
      this.dragCenter = new Vector3f(this.pos[this.selected]);
      this.dragEuler = this.pose.euler[this.selected].clone();
      final int parent = this.rig.parents[this.selected];
      this.dragParent = parent < 0 ? new Matrix3f() : new Matrix3f(this.rot[parent]);
    }
    this.forceUndoPoint();
    this.lastEditNanos = System.nanoTime() + 3_600_000_000_000L; // the whole drag is one undo step
    this.frozenShiftY = this.lastShiftY; // the floor lock re-applies when the drag ends, so the pivot does not slide under the cursor

    // Face-on ring: angle between the grab point and the cursor around the ring axis (exact). Edge-on ring: drag along the ring's screen tangent.
    final Vector3f toCenter = new Vector3f(this.dragCenter).sub(this.viewportCamera.eyeSource()).normalize();
    this.dragLinear = Math.abs(toCenter.dot(this.dragNormal)) < 0.3f;
    this.dragStart = null;
    if(!this.dragLinear) {
      final Vector3f hit = this.hitPlane(px, py);
      this.dragStart = hit == null ? null : this.planar(hit);
      this.dragLinear = this.dragStart == null;
    }
    if(this.dragLinear) {
      this.beginLinearDrag(px, py);
    }
  }

  private void beginLinearDrag(final double px, final double py) {
    final Vector3f u = perpendicular(this.dragNormal);
    final Vector3f v = new Vector3f(this.dragNormal).cross(u);
    final float radius = this.unit * 12f * this.viewportCamera.zoomFactor() / (float)S;
    final Point2D centerPx = this.projectLocal(this.dragCenter);
    int best = 0;
    double bestDistance = Double.MAX_VALUE;
    double extent = 1;
    final int samples = 96;
    for(int i = 0; i < samples; i++) {
      final double a = 2 * Math.PI * i / samples;
      final Point2D p = this.projectLocal(new Vector3f(this.dragCenter).fma((float)(Math.cos(a) * radius), u).fma((float)(Math.sin(a) * radius), v));
      if(p == null || centerPx == null) {
        continue;
      }
      extent = Math.max(extent, p.distance(centerPx));
      final double d = Math.hypot(p.getX() - px, p.getY() - py);
      if(d < bestDistance) {
        bestDistance = d;
        best = i;
      }
    }
    final double a0 = 2 * Math.PI * best / samples;
    final double eps = 0.05;
    final Point2D before = this.projectLocal(new Vector3f(this.dragCenter).fma((float)(Math.cos(a0 - eps) * radius), u).fma((float)(Math.sin(a0 - eps) * radius), v));
    final Point2D after = this.projectLocal(new Vector3f(this.dragCenter).fma((float)(Math.cos(a0 + eps) * radius), u).fma((float)(Math.sin(a0 + eps) * radius), v));
    this.dragStartX = px;
    this.dragStartY = py;
    this.dragRadiusPx = extent;
    if(before != null && after != null && before.distance(after) > 1e-6) {
      final Point2D t = after.subtract(before).normalize();
      this.dragTangent = t;
    } else {
      this.dragTangent = new Point2D(1, 0);
    }
  }

  private Vector3f planar(final Vector3f hit) {
    final Vector3f v = new Vector3f(hit).sub(this.dragCenter);
    v.fma(-v.dot(this.dragNormal), this.dragNormal);
    return v.lengthSquared() < 1e-10f ? null : v.normalize();
  }

  /** Continues the ring drag with the mouse at the given viewport position. */
  public void dragRing(final double px, final double py) {
    if(this.dragAxis < 0) {
      return;
    }
    if(this.dragLinear) {
      final double along = (px - this.dragStartX) * this.dragTangent.getX() + (py - this.dragStartY) * this.dragTangent.getY();
      this.rotateAboutAxis((float)(along / this.dragRadiusPx));
      return;
    }
    if(this.dragStart == null) {
      return;
    }
    final Vector3f hit = this.hitPlane(px, py);
    if(hit == null) {
      return;
    }
    final Vector3f cur = this.planar(hit);
    if(cur == null) {
      return;
    }
    final float angle = (float)Math.atan2(this.dragNormal.dot(new Vector3f(this.dragStart).cross(cur)), this.dragStart.dot(cur));
    this.rotateAboutAxis(angle);
  }

  /** The gizmo maths: rotate the selected joint by {@code angle} (radians) about the ring axis fixed at drag start, from the pose at drag start. */
  public void rotateAboutAxis(final float angle) {
    final Matrix3f d = new Matrix3f().rotation(angle, this.dragNormal.x, this.dragNormal.y, this.dragNormal.z);
    if(this.selected == WEAPON) {
      final Matrix3f q0 = StudioRig.eulerMatrix(this.dragEuler[0], this.dragEuler[1], this.dragEuler[2]);
      this.pose.weaponEuler = StudioRig.eulerAngles(new Matrix3f(d).mul(q0));
      if(this.weaponConstraint.mode == StudioWeaponConstraint.Mode.TWO_HAND_WEAPON_DRIVEN) {
        this.solveWeaponConstraint();
      } else {
        this.captureActiveHandRelative();
        this.markDirty();
      }
      if(this.ikMode && this.activeIkLimb != null) {
        this.initIkLimbFromPose(this.activeIkLimb);
      }
      this.autosave.playFromStart();
      this.refreshControls();
      return;
    }
    final Matrix3f b = this.rig.frame(this.selected);
    final Matrix3f q0 = StudioRig.eulerMatrix(this.dragEuler[0], this.dragEuler[1], this.dragEuler[2]);
    // M' = D * M  with  M = Mp * B * Q * B^T   =>   Q' = B^T * Mp^T * D * Mp * B * Q
    final Matrix3f q = new Matrix3f(b).transpose().mul(new Matrix3f(this.dragParent).transpose()).mul(d).mul(this.dragParent).mul(b).mul(q0);
    this.applyEuler(this.selected, StudioRig.eulerAngles(q));
  }

  /** Test hook: pick ring {@code axis} and rotate it by {@code degrees} as a drag would. */
  public void dragRingByAngle(final int axis, final float degrees) {
    this.beginRingDrag(axis, this.sub.getWidth() / 2, this.sub.getHeight() / 2);
    this.dragNormal = this.ringAxis(axis);
    this.rotateAboutAxis(degrees * DEG);
    this.endRingDrag();
  }

  public void endRingDrag() {
    this.dragAxis = -1;
    this.frozenShiftY = null;
    this.lastEditNanos = System.nanoTime();
    this.markDirty();
  }

  // ---- IK editing (Milestones B, C, D)

  public boolean isIkMode() {
    return this.ikMode;
  }

  public StudioIK.SolveResult ikResult() {
    return this.ikResult;
  }

  public void setIkMode(final boolean enabled) {
    if(this.ikMode == enabled) {
      return;
    }
    this.ikMode = enabled;
    this.btnModeFk.setSelected(!enabled);
    this.btnModeIk.setSelected(enabled);
    if(enabled) {
      StudioIK.Limb limb = this.selected >= 0 ? this.ik.limbForAnyJoint(this.selected) : null;
      if(limb == null) {
        limb = this.activeIkLimb != null ? this.activeIkLimb : StudioIK.Limb.RIGHT_ARM;
      }
      this.selectIkLimb(limb);
    } else {
      this.updateIkControls();
      this.updateOverlay();
    }
  }

  public void selectIkLimb(final StudioIK.Limb limb) {
    if(limb == null || this.ik.chain(limb) == null) {
      return;
    }
    this.initIkLimbFromPose(limb);
    final StudioIK.Chain chain = this.ik.chain(limb);
    this.select(chain.end);
    this.updateIkControls();
  }

  private void initIkLimbFromPose(final StudioIK.Limb limb) {
    final StudioIK.Chain chain = this.ik.chain(limb);
    if(chain == null) {
      return;
    }
    this.activeIkLimb = limb;
    this.rot = this.rig.rotations(this.pose.euler);
    final Vector3f[] modelPos = this.rig.positions(this.rot);
    final Vector3f shift = new Vector3f(this.pose.rootOffset[0], this.lastShiftY, this.pose.rootOffset[2]);
    this.ikTargetWorld.set(modelPos[chain.end]).add(shift);
    this.ikBasePoleDir.set(this.ik.inferPoleDirection(limb, modelPos));
    this.ikPoleDir.set(this.ikBasePoleDir);
    this.ikPoleRollDeg = 0f;
    this.ikMaintainRot.set(this.rot[chain.end]);
    this.ikResult.solved = true;
    this.ikResult.reachable = true;
    this.ikResult.reachErrorM = 0f;
    this.ikResult.targetPos.set(modelPos[chain.end]);
    this.ikResult.actualEndPos.set(modelPos[chain.end]);
    this.ikResult.actualMidPos.set(modelPos[chain.mid]);
    this.ikResult.usedPoleDir.set(this.ikPoleDir);
  }

  public void setIkMaintainOrientation(final boolean maintain) {
    this.ikMaintainOrientBox.setSelected(maintain);
    if(maintain && this.activeIkLimb != null) {
      final StudioIK.Chain c = this.ik.chain(this.activeIkLimb);
      if(c != null) {
        this.rot = this.rig.rotations(this.pose.euler);
        this.ikMaintainRot.set(this.rot[c.end]);
      }
    }
  }

  public void setIkPoleRollDegrees(final float deg) {
    this.ikPoleRollDeg = deg;
    if(this.ikMode && this.activeIkLimb != null) {
      this.forceUndoPoint();
      this.solveIkFromTarget();
    }
  }

  public void setIkTargetWorld(final Vector3f targetWorld) {
    this.ikTargetWorld.set(targetWorld);
    if(this.activeIkLimb != null) {
      this.solveIkFromTarget();
    }
  }

  public void resetIkTarget() {
    if(this.activeIkLimb == null) {
      return;
    }
    final StudioIK.Chain c = this.ik.chain(this.activeIkLimb);
    if(c == null) {
      return;
    }
    this.forceUndoPoint();
    if(this.clip != null) {
      this.clip.sample(this.playheadKeyPos, this.nativeSamplePose);
      final Matrix3f[] nRot = this.rig.rotations(this.nativeSamplePose.euler);
      final Vector3f[] nPos = this.clip.skinJointPositions(this.rig, nRot, this.playheadKeyPos);
      float shiftY = this.nativeSamplePose.rootOffset[1];
      if(this.nativeSamplePose.ground) {
        final float[] tmpSkin = new float[this.rig.vertexCount * 3];
        this.rig.skin(nRot, nPos, tmpSkin, null, this.clip.usesDualQuaternionSkinning());
        float low = Float.MAX_VALUE;
        for(int i = 1; i < tmpSkin.length; i += 3) {
          low = Math.min(low, tmpSkin[i]);
        }
        shiftY = this.restMinY - low;
      }
      this.ikTargetWorld.set(nPos[c.end]).add(this.nativeSamplePose.rootOffset[0], shiftY, this.nativeSamplePose.rootOffset[2]);
    } else {
      this.ikTargetWorld.set(this.rig.pivots[c.end]);
    }
    this.editRefused = false;
    this.solveIkFromTarget();
    if(!this.editRefused) {
      this.say("Reset IK target for " + this.activeIkLimb.label);
    }
  }

  public void beginIkDrag(final int axis, final double px, final double py) {
    final boolean isWeapon = this.selected == WEAPON && this.weapon != null;
    if(!isWeapon && (!this.ikMode || this.activeIkLimb == null)) {
      return;
    }
    this.ikDragAxis = axis;
    this.ikDragAxisVec = new Vector3f(axis == 0 ? 1 : 0, axis == 1 ? 1 : 0, axis == 2 ? 1 : 0);
    final Vector3f origin = isWeapon
      ? new Vector3f(this.pose.weaponPos[0], this.pose.weaponPos[1], this.pose.weaponPos[2])
      : this.ikTargetWorld;
    final Vector3f toCam = new Vector3f(this.viewportCamera.eyeSource()).sub(origin);
    if(toCam.lengthSquared() < 1e-8f) {
      toCam.set(0, 0, 1);
    } else {
      toCam.normalize();
    }
    final Vector3f perp = new Vector3f(this.ikDragAxisVec).cross(toCam);
    if(perp.lengthSquared() < 1e-6f) {
      perp.set(perpendicular(this.ikDragAxisVec));
    }
    this.ikDragNormal = new Vector3f(perp).cross(this.ikDragAxisVec).normalize();
    this.dragCenter = new Vector3f(origin);
    this.dragNormal = this.ikDragNormal;
    final Vector3f hit = this.hitPlane(px, py);
    this.ikDragStartHit = hit != null ? hit : new Vector3f(origin);
    this.ikDragStartTarget = new Vector3f(origin);
    this.forceUndoPoint();
    this.lastEditNanos = System.nanoTime() + 3_600_000_000_000L;
    this.frozenShiftY = this.lastShiftY;
  }

  public void dragIk(final double px, final double py) {
    if(this.ikDragAxis < 0 || this.ikDragStartHit == null) {
      return;
    }
    this.dragCenter = this.ikDragStartHit;
    this.dragNormal = this.ikDragNormal;
    final Vector3f hit = this.hitPlane(px, py);
    if(hit == null) {
      return;
    }
    final float rawDelta = new Vector3f(hit).sub(this.ikDragStartHit).dot(this.ikDragAxisVec);
    final float delta = Math.max(-10f, Math.min(10f, rawDelta));
    final Vector3f next = new Vector3f(this.ikDragStartTarget).fma(delta, this.ikDragAxisVec);
    if(this.selected == WEAPON && this.weapon != null) {
      if(this.viewportCamera.eyeSource().distance(next) < 0.35f) {
        return;
      }
      this.pose.weaponPos[0] = next.x;
      this.pose.weaponPos[1] = next.y;
      this.pose.weaponPos[2] = next.z;
      if(this.weaponConstraint.mode == StudioWeaponConstraint.Mode.TWO_HAND_WEAPON_DRIVEN) {
        this.solveWeaponConstraint();
      } else {
        this.captureActiveHandRelative();
        this.markDirty();
      }
      this.autosave.playFromStart();
      this.refreshControls();
      return;
    }
    this.ikTargetWorld.set(next);
    this.solveIkFromTarget();
  }

  public void endIkDrag() {
    this.ikDragAxis = -1;
    this.frozenShiftY = null;
    this.lastEditNanos = System.nanoTime();
    this.markDirty();   // Auto Key records there, and only when the drag changed the pose
  }

  private void solveIkFromTarget() {
    if(this.activeIkLimb == null) {
      return;
    }
    if(this.contacts.of(this.activeIkLimb).locked && this.contacts.of(this.activeIkLimb).captured) {
      final String m = limbName(this.activeIkLimb) + " is " + (this.activeIkLimb.isLeg ? "planted" : "anchored") + ". Release it to move it by hand, or move its held spot (Advanced) or press Capture current position.";
      this.say(m);
      this.notice(m);
      return;
    }
    final StudioIK.Chain c = this.ik.chain(this.activeIkLimb);
    if(c == null) {
      return;
    }
    final float shiftY = this.frozenShiftY != null ? this.frozenShiftY : this.lastShiftY;
    final Vector3f shift = new Vector3f(this.pose.rootOffset[0], shiftY, this.pose.rootOffset[2]);
    final Vector3f targetModel = new Vector3f(this.ikTargetWorld).sub(shift);

    // Rotate base pole direction around the limb ray by ikPoleRollDeg
    this.rot = this.rig.rotations(this.pose.euler);
    final Vector3f[] modelPos = this.rig.positions(this.rot);
    final Vector3f ray = new Vector3f(targetModel).sub(modelPos[c.upper]);
    final Vector3f pole = new Vector3f(this.ikBasePoleDir);
    if(Math.abs(this.ikPoleRollDeg) > 1e-3f && ray.lengthSquared() > 1e-8f) {
      ray.normalize();
      new Matrix3f().rotation((float) Math.toRadians(this.ikPoleRollDeg), ray.x, ray.y, ray.z).transform(pole);
    }

    this.ik.solveModelSpace(
      this.activeIkLimb,
      this.pose,
      targetModel,
      pole,
      this.limits.isSelected(),
      this.ikMaintainOrientBox.isSelected() ? this.ikMaintainRot : null,
      this.ikResult
    );
    if(this.weaponConstraint.mode == StudioWeaponConstraint.Mode.TWO_HAND_HAND_DRIVEN) {
      this.solveWeaponConstraint();
    } else {
      this.markDirty();
    }
    this.autosave.playFromStart();
    this.refreshControls();
  }

  void setLiveObservationUi(final boolean value) {
    this.setPlaying(false);
    this.modelGroup.setVisible(!value);
    this.overlay.setVisible(!value);
    this.windowLayout.setEditingPanelsDisabled(value);
    this.root.getTop().setDisable(value);
    final Tab liveTab = this.inspectorTabList.get(InspectorTab.LIVE_GAME);
    for(final Tab tab : this.inspectorTabs.getTabs()) {
      if(tab != liveTab) {
        tab.setDisable(value);
      }
    }
    if(value) {
      this.selectInspectorTab(InspectorTab.LIVE_GAME);
    }
  }

  void openLiveTimeline(final ProductionBaseline.Reference reference, final StudioCorrectionLayer layer) {
    this.installClipFile(reference.file(), reference.clip());
    if(layer != null) {
      this.correctionLayer.set(layer);
      this.applyPlayheadPose();
      this.refreshBlendControls();
      this.updateTimelineUi();
    }
    this.setObserving(false);
    this.setTimelineCollapsed(false, false);
  }

  float followLivePlayhead(final float keyPos) {
    final int last = this.clip.keyframeCount() - 1;
    this.playing = false;
    this.parkFrameDraft();
    this.playheadKeyPos = Math.max(0f, Math.min(last, keyPos));
    this.applyPlayheadPose();
    return this.playheadKeyPos;
  }

  boolean controlEventsSuppressed() {
    return this.suppress;
  }

  void setControlEventsSuppressed(final boolean suppress) {
    this.suppress = suppress;
  }

  boolean hasUnsavedFrameEdits() {
    return this.unsavedFrameEdits;
  }

  boolean hasRetainedDraft() {
    return this.retainedDraft != null;
  }

  StudioWeapon selectedWeapon() {
    return this.weapon;
  }

  StudioCorrectionLayer.Scope correctionScope() {
    return this.scopeBox.getValue();
  }

  BodyRegion liveRegion() {
    return this.regionBox.getValue();
  }

  void registerModeControl(final String id, final javafx.scene.Node control) {
    this.modeNodes.put(id, control);
  }

  javafx.scene.Node liveControl(final String id) {
    return this.modeNodes.get(id);
  }

  // Live Game entry points used by the editor, Explorer and fixtures.

  static Path launchSessionFile() {
    return StudioLiveGamePanel.launchSessionFile();
  }

  void setObserving(final boolean value) {
    this.liveGame.setObserving(value);
  }

  static String cleanSessionPathText(final String raw) {
    return StudioLiveGamePanel.cleanSessionPathText(raw);
  }

  boolean applyLiveSessionFieldText() {
    return this.liveGame.applyLiveSessionFieldText();
  }

  void setLiveSessionFile(final Path p) {
    this.liveGame.setLiveSessionFile(p);
  }

  public void liveConnect() {
    this.liveGame.liveConnect();
  }

  public void liveDisconnect() {
    this.liveGame.liveDisconnect();
  }

  public void liveShutdown() {
    this.liveGame.liveShutdown();
  }

  String livePreviewBlocked() {
    return this.liveGame.livePreviewBlocked();
  }

  public void livePreviewInGame() {
    this.liveGame.livePreviewInGame();
  }

  public void liveRestoreProduction() {
    this.liveGame.liveRestoreProduction();
  }

  public void liveCaptureNow() {
    this.liveGame.liveCaptureNow();
  }

  String liveImportBlocked() {
    return this.liveGame.liveImportBlocked();
  }

  StudioKeyOps.Result importCapturedPose(final boolean replace) {
    return this.liveGame.importCapturedPose(replace);
  }

  String livePreviewStatusText(final LiveSnapshot.Instance sel) {
    return this.liveGame.livePreviewStatusText(sel);
  }

  String liveCaptureStatusText() {
    return this.liveGame.liveCaptureStatusText();
  }

  public void selftestLive() {
    this.liveGame.selftestLive();
  }

  javafx.scene.control.TextField liveSessionFieldForTest() {
    return this.liveGame.liveSessionFieldForTest();
  }

  Button liveConnectButtonForTest() {
    return this.liveGame.liveConnectButtonForTest();
  }

  Path liveSessionFileForTest() {
    return this.liveGame.liveSessionFileForTest();
  }

  void setSessionForTest(final Path p) {
    this.liveGame.setSessionForTest(p);
  }

  float playheadKeyPosForTest() {
    return this.playheadKeyPos;
  }

  String liveDiagnosticsForTest() {
    return this.liveGame.liveDiagnosticsForTest();
  }

  int liveInstanceCountForTest() {
    return this.liveGame.liveInstanceCountForTest();
  }

  void selectLiveInstanceForTest(final String id) {
    this.liveGame.selectLiveInstanceForTest(id);
  }

  LiveGameClient liveClientForTest() {
    return this.liveGame.liveClientForTest();
  }

  void setLiveClientFactoryForTest(final java.util.function.BiFunction<Path, LiveGameClient.Listener, LiveGameClient> f) {
    this.liveGame.setLiveClientFactoryForTest(f);
  }

  void setLiveRegistryDirForTest(final Path dir) {
    this.liveGame.setLiveRegistryDirForTest(dir);
  }

  void setLiveAutoClientFactoryForTest(final java.util.function.BiFunction<LiveGameClient.SessionResolver, LiveGameClient.Listener, LiveGameClient> f) {
    this.liveGame.setLiveAutoClientFactoryForTest(f);
  }

  java.util.List<String> liveGameChoicesForTest() {
    return this.liveGame.liveGameChoicesForTest();
  }

  boolean liveGameChoiceVisibleForTest() {
    return this.liveGame.liveGameChoiceVisibleForTest();
  }

  void chooseLiveGameForTest(final int index) {
    this.liveGame.chooseLiveGameForTest(index);
  }

  String livePreviewStatusForTest() {
    return this.liveGame.livePreviewStatusForTest();
  }

  String liveCaptureStatusForTest() {
    return this.liveGame.liveCaptureStatusForTest();
  }

  boolean liveButtonDisabledForTest(final String which) {
    return this.liveGame.liveButtonDisabledForTest(which);
  }

  boolean liveNodeVisibleForTest(final String id) {
    return this.liveGame.liveNodeVisibleForTest(id);
  }

  void setLiveCaptureForTest(final com.google.gson.JsonObject c) {
    this.liveGame.setLiveCaptureForTest(c);
  }

  public boolean livePinCurrent() {
    return this.liveGame.livePinCurrent();
  }

  LiveSnapshot.Instance liveLatchedForTest() {
    return this.liveGame.liveLatchedForTest();
  }

  public boolean livePinRecent() {
    return this.liveGame.livePinRecent();
  }

  boolean livePinRecentAt(final int idx) {
    return this.liveGame.livePinRecentAt(idx);
  }

  java.util.List<LiveSnapshot.Instance> liveRecentForTest(final String character) {
    return this.liveGame.liveRecentForTest(character);
  }

  static Path configuredCorrectionsDir() {
    return StudioLiveGamePanel.configuredCorrectionsDir();
  }

  void applyInstalledCorrection(final Path corrFile, final String displayName, final BattleTimelineResolver.CorrectionState corrState) {
    if(corrFile == null || this.clip == null) {
      return;
    }
    final String tag = corrState == BattleTimelineResolver.CorrectionState.ENGINE_ACTIVE
      ? "engine-active installed correction"
      : "unapplied local export";
    try {
      final StudioCorrectionLayer loadedLayer = StudioProjectIO.loadCorrectionFile(this.rig, this.clip, corrFile);
      this.correctionLayer.keyframes.clear();
      this.correctionLayer.keyframes.addAll(loadedLayer.keyframes);
      this.correctionLayer.blendRangeEnabled = loadedLayer.blendRangeEnabled;
      this.correctionLayer.blendInStart = loadedLayer.blendInStart;
      this.correctionLayer.blendInEnd = loadedLayer.blendInEnd;
      this.correctionLayer.blendOutStart = loadedLayer.blendOutStart;
      this.correctionLayer.blendOutEnd = loadedLayer.blendOutEnd;
      this.correctionLayer.strength = loadedLayer.strength;
      this.correctionLayer.easing = loadedLayer.easing;
      this.correctionLayer.holdPose = loadedLayer.holdPose;
      this.refreshControls();
      this.refreshBlendControls();
      this.refreshLive();
      this.say("Opened full timeline " + displayName + " with " + tag + " " + corrFile.getFileName() + ".");
    } catch(final IOException ex) {
      this.say("Opened full timeline " + displayName + " (" + tag + " skipped: " + ex.getMessage() + ").");
    }
  }

  public boolean liveOpenFullTimeline() {
    return this.liveGame.liveOpenFullTimeline();
  }

  void injectLiveForTest(final LiveGameClient.Status status, final LiveSnapshot snap) {
    this.liveGame.injectLiveForTest(status, snap);
  }

  String liveCompatibilityText(final LiveSnapshot.Instance i) {
    return this.liveGame.liveCompatibilityText(i);
  }

  String liveInfoText() {
    return this.liveGame.liveInfoText();
  }

  String liveStatusText() {
    return this.liveGame.liveStatusText();
  }

  String liveFollowIncompatibility(final LiveSnapshot.Instance sel) {
    return this.liveGame.liveFollowIncompatibility(sel);
  }

  public void liveStopFollowing() {
    this.liveGame.liveStopFollowing();
  }

  void setLiveFollowForTest(final boolean on) {
    this.liveGame.setLiveFollowForTest(on);
  }

  String liveFollowStatusForTest() {
    return this.liveGame.liveFollowStatusForTest();
  }

  String liveGameStatusForTest() {
    return this.liveGame.liveGameStatusForTest();
  }

  String liveSyncInfoForTest() {
    return this.liveGame.liveSyncInfoForTest();
  }

  boolean liveGameButtonDisabledForTest(final String which) {
    return this.liveGame.liveGameButtonDisabledForTest(which);
  }

  long liveFollowMovesForTest() {
    return this.liveGame.liveFollowMovesForTest();
  }

  boolean unsavedFrameEditsForTest() {
    return this.unsavedFrameEdits;
  }

  CheckBox autoKeyBoxForTest() {
    return this.autoKeyBox;
  }

  void setAutoKeyForTest(final boolean on) {
    this.autoKeyBox.setSelected(on);
  }

  public void liveGamePause() {
    this.liveGame.liveGamePause();
  }

  public void liveGameResume() {
    this.liveGame.liveGameResume();
  }

  public void liveGameStep(final boolean key) {
    this.liveGame.liveGameStep(key);
  }

  void refreshLive() {
    this.liveGame.refreshLive();
  }

  // ================= Phase 10: environmental contact constraints (editor only; reuses StudioIK; nothing here is exported or replayed) =================

  public StudioContacts contacts() {
    return this.contacts;
  }

  /** The scene shift of a pose, consistent with how the viewport draws it (honours the frozen floor height during an IK drag). */
  private Vector3f contactShiftOf(final StudioPose p) {
    final Vector3f s = StudioContactApply.shiftOf(this.rig, p);
    if(p.ground && this.frozenShiftY != null) {
      s.y = this.frozenShiftY;
    }
    return s;
  }

  /** Height of the reference plane in scene coordinates (metres): the user's value, or the rig's rest floor. */
  public float contactPlaneHeight() {
    return this.contacts.planeSet ? this.contacts.planeHeightM : this.restMinY;
  }

  static String limbName(final StudioIK.Limb l) {
    return switch(l) {
      case RIGHT_ARM -> "Right hand";
      case LEFT_ARM -> "Left hand";
      case RIGHT_LEG -> "Right foot";
      case LEFT_LEG -> "Left foot";
    };
  }

  /** Why a contact cannot be planted or locked now, or null. Never silently disables another constraint. */
  public String contactBlocked(final StudioIK.Limb limb) {
    if(this.ik.chain(limb) == null) {
      return "This character has no " + (limb.isLeg ? "leg" : "arm") + " chain for " + limbName(limb).toLowerCase() + ".";
    }
    if(this.clip != null && this.mode != ExperienceMode.ADVANCED && !this.replaySupport().joints()) {
      return "The game cannot replay joint corrections for this animation, so contacts are not offered here. " + this.replaySupport().note();
    }
    if(this.clip != null && this.previewMode == PreviewMode.NATIVE) {
      return "The view is set to Original, which shows the animation without your changes. Switch to Corrected to plant a contact.";
    }
    if(!limb.isLeg && this.weaponConstraint.isTwoHandedActive() && (this.weaponConstraint.primary.limb == limb || this.weaponConstraint.secondary.limb == limb)) {
      return "The weapon's two-hand grip is holding the " + limbName(limb).toLowerCase() + ". A contact would fight the grip, so it is refused. Set the weapon constraint to Free Weapon or Single-Hand first.";
    }
    return null;
  }

  /** Screenshot hook (selftest only): plants the listed limbs (e.g. "LEFT_LEG,RIGHT_LEG"), then moves the pelvis down by {@code rootDy} metres. */
  public void selftestContacts(final String limbs, final float rootDy, final boolean plane) {
    for(final String n : limbs.split(",")) {
      this.plantContact(StudioIK.Limb.valueOf(n.trim()));
    }
    this.ikLimbBox.setValue(StudioIK.Limb.valueOf(limbs.split(",")[0].trim()));
    this.contacts.showPlane = plane;
    this.pose.rootOffset[1] += rootDy;
    this.markDirty();
    this.flush();
    this.refreshContactUi();
    this.updateOverlay();
    this.selectInspectorTab(InspectorTab.IK);
    final Tab shown = this.inspectorTabs.getSelectionModel().getSelectedItem();
    if(shown != null && shown.getContent() instanceof ScrollPane sp) {
      javafx.application.Platform.runLater(() -> javafx.application.Platform.runLater(() -> {
        if(!this.disposed) {
          sp.setVvalue(1.0);   // show the contact section in the screenshot
        }
      }));
    }
  }

  /** Captures where the contact point is now and holds it there ("Plant Foot" / "Anchor Hand"). One undo step. */
  public boolean plantContact(final StudioIK.Limb limb) {
    final String why = this.contactBlocked(limb);
    if(why != null) {
      this.say("Contact refused: " + why);
      this.notice("Contact refused: " + why);
      return false;
    }
    this.flush();
    this.forceUndoPoint();
    final Vector3f shift = this.contactShiftOf(this.pose);
    final StudioContacts.Contact c = this.contacts.capture(this.rig, this.ik, this.pose, shift, limb);
    c.locked = true;
    this.afterContactChange((limb.isLeg ? "Planted " : "Anchored ") + limbName(limb).toLowerCase() + " at " + String.format("%.1f, %.1f, %.1f cm", c.targetWorld.x * 100f, c.targetWorld.y * 100f, c.targetWorld.z * 100f));
    return true;
  }

  /** Holds a previously captured spot again (after Release). Plants at the current position when nothing was captured. */
  public boolean lockContact(final StudioIK.Limb limb) {
    final StudioContacts.Contact c = this.contacts.of(limb);
    if(!c.captured) {
      return this.plantContact(limb);
    }
    final String why = this.contactBlocked(limb);
    if(why != null) {
      this.say("Contact refused: " + why);
      this.notice("Contact refused: " + why);
      return false;
    }
    this.forceUndoPoint();
    c.locked = true;
    this.afterContactChange("Holding " + limbName(limb).toLowerCase() + " at its remembered spot");
    return true;
  }

  /** Stops holding the contact; the limb stays where it is and the spot is remembered. One undo step. */
  public void releaseContact(final StudioIK.Limb limb) {
    final StudioContacts.Contact c = this.contacts.of(limb);
    if(!c.locked) {
      this.say(limbName(limb) + " is not planted.");
      return;
    }
    this.forceUndoPoint();
    c.locked = false;
    this.afterContactChange("Released " + limbName(limb).toLowerCase());
  }

  /** Forgets the contact entirely (spot, offset and orientation lock). */
  public void resetContact(final StudioIK.Limb limb) {
    this.forceUndoPoint();
    this.contacts.resetLimb(limb);
    this.afterContactChange("Reset " + limbName(limb).toLowerCase() + " contact");
  }

  /** Re-captures the contact point at its current position (keeps the lock state). */
  public void recaptureContact(final StudioIK.Limb limb) {
    this.flush();
    this.forceUndoPoint();
    final boolean wasLocked = this.contacts.of(limb).locked;
    this.contacts.capture(this.rig, this.ik, this.pose, this.contactShiftOf(this.pose), limb);
    this.contacts.of(limb).locked = wasLocked;
    this.afterContactChange("Captured the current position of the " + limbName(limb).toLowerCase());
  }

  /** Moves the held spot (scene coordinates, metres). The limb follows when it can reach; otherwise it is reported, not stretched. */
  public void setContactTarget(final StudioIK.Limb limb, final Vector3f worldM) {
    this.flush();
    this.forceUndoPoint();
    final StudioContacts.Contact c = this.contacts.of(limb);
    if(!c.captured) {
      this.contacts.capture(this.rig, this.ik, this.pose, this.contactShiftOf(this.pose), limb);
    }
    c.targetWorld.set(worldM);
    this.afterContactChange("Moved the " + limbName(limb).toLowerCase() + " contact to " + String.format("%.1f, %.1f, %.1f cm", worldM.x * 100f, worldM.y * 100f, worldM.z * 100f));
  }

  /** Puts the held spot on the reference plane (keeps its horizontal position). */
  public void snapContactToPlane(final StudioIK.Limb limb) {
    final StudioContacts.Contact c = this.contacts.of(limb);
    if(!c.captured) {
      this.say("Plant or capture the " + limbName(limb).toLowerCase() + " first.");
      return;
    }
    this.setContactTarget(limb, new Vector3f(c.targetWorld.x, this.contactPlaneHeight(), c.targetWorld.z));
  }

  public void setContactPlaneHeight(final float metres) {
    this.forceUndoPoint();
    this.contacts.planeHeightM = metres;
    this.contacts.planeSet = true;
    this.afterContactChange("Reference plane height " + String.format("%.1f cm", metres * 100f));
  }

  public void setContactPlaneVisible(final boolean visible) {
    if(this.contacts.showPlane != visible) {
      this.forceUndoPoint();
    }
    this.contacts.showPlane = visible;
    this.updateOverlay();
  }

  /** Keeps the foot's or hand's own angle fixed while the limb moves (uses StudioIK's orientation support). Reported when the wrist or ankle limit prevents it. */
  public void setContactOrientationLock(final StudioIK.Limb limb, final boolean on) {
    final StudioContacts.Contact c = this.contacts.of(limb);
    if(!c.captured) {
      this.say("Plant or capture the " + limbName(limb).toLowerCase() + " first.");
      return;
    }
    this.flush();
    this.forceUndoPoint();
    if(on) {
      final StudioIK.Chain ch = this.ik.chain(limb);
      c.orientation.set(this.rig.rotations(this.pose.euler)[ch.end]);
    }
    c.lockOrientation = on;
    this.afterContactChange((on ? "Keeping the angle of the " : "Letting the angle of the ") + limbName(limb).toLowerCase() + (on ? " fixed" : " follow the leg"));
  }

  /** Sets how far below the foot joint the sole is (cm), then re-captures so nothing jumps. Marks the offset as set by hand. */
  public void setContactSoleDrop(final StudioIK.Limb limb, final float cm) {
    final StudioContacts.Contact c = this.contacts.of(limb);
    this.flush();
    this.forceUndoPoint();
    final boolean wasLocked = c.locked;
    c.offsetLocal.set(0, -Math.max(0f, cm) / 100f, 0);
    c.offsetSource = StudioContacts.OffsetSource.MANUAL;
    this.contacts.capture(this.rig, this.ik, this.pose, this.contactShiftOf(this.pose), limb);
    c.locked = wasLocked;
    this.afterContactChange("Contact point of the " + limbName(limb).toLowerCase() + " set to " + String.format("%.1f cm", Math.max(0f, cm)) + " below the joint");
  }

  /** A contact tool leaves what it moved as a draft; K or Apply writes it, Auto Key does not. */
  private void afterContactChange(final String message) {
    this.contactAction = true;
    this.editRefused = false;
    try {
      this.markDirty();
    } finally {
      this.contactAction = false;
    }
    this.flush();
    this.autosave.playFromStart();
    this.refreshControls();
    this.updateOverlay();
    if(!this.editRefused) {
      this.say(message);
    }
  }

  /** Called from markDirty: re-solves the held limbs for the pose that was just edited. The root, other limbs and the weapon are never touched. */
  private void enforceContacts() {
    if(this.contactBusy || !this.contacts.anyLocked()) {
      return;
    }
    if(this.clip != null && this.previewMode == PreviewMode.NATIVE) {
      return;   // Original shows the animation exactly as it is
    }
    this.contactBusy = true;
    try {
      this.contacts.enforce(this.rig, this.ik, this.pose, this::contactShiftOf, this.limits.isSelected());
    } finally {
      this.contactBusy = false;
    }
    this.refreshContactUi();
  }

  /** A hand contact and a two-hand weapon grip on the same hand are refused (no new whole-body solver). Called when a project is loaded: the contact is released, never the grip. */
  private void reconcileContactConflicts() {
    if(!this.weaponConstraint.isTwoHandedActive()) {
      return;
    }
    for(final StudioContacts.Contact c : this.contacts.all()) {
      if(c.locked && !c.limb.isLeg && (this.weaponConstraint.primary.limb == c.limb || this.weaponConstraint.secondary.limb == c.limb)) {
        c.locked = false;
        this.notice("The " + limbName(c.limb).toLowerCase() + " contact was released: the weapon's two-hand grip holds that hand.");
      }
    }
  }

  /** Why the weapon constraint mode cannot change to {@code mode} because of a held hand contact, or null. */
  private String weaponModeBlockedByContact(final StudioWeaponConstraint.Mode mode) {
    if(mode != StudioWeaponConstraint.Mode.TWO_HAND_HAND_DRIVEN && mode != StudioWeaponConstraint.Mode.TWO_HAND_WEAPON_DRIVEN) {
      return null;
    }
    for(final StudioContacts.Contact c : this.contacts.locked()) {
      if(!c.limb.isLeg && (this.weaponConstraint.primary.limb == c.limb || this.weaponConstraint.secondary.limb == c.limb)) {
        return "the " + limbName(c.limb).toLowerCase() + " is anchored by a contact. Release it first; a contact and a two-hand grip would fight over that hand.";
      }
    }
    return null;
  }

  // ---- applying contacts to keyframes

  /** Why contacts cannot be applied to keys now, or null. */
  public String contactApplyBlocked() {
    if(this.clip == null) {
      return "Open an animation first (Load Animation); contacts can be applied to keys only on an animation.";
    }
    if(!this.contacts.anyLocked()) {
      return "Plant a foot or anchor a hand first.";
    }
    final ReplaySupport rs = this.replaySupport();
    if(!rs.joints()) {
      return "The game does not replay corrections for this character's battle animations yet" + (rs.note().isEmpty() ? "." : ". " + rs.note());
    }
    return null;
  }

  /** What Apply would do, without changing anything (a dry run on a copy of the layer). */
  public StudioContactApply.Plan previewContactApply(final java.util.List<Float> positions, final boolean allowNewKeys) {
    return StudioContactApply.run(this.rig, this.ik, this.clip, this.correctionLayer.copy(), this.contacts, positions, allowNewKeys, this.limits.isSelected(), this.weapon != null ? this.weapon.handJoint : "RightHand");
  }

  /**
   * Applies the held contacts to the given key positions as ONE undo step: the joints of the held limbs that change become ordinary active joints of the key; a position with no key gets a new key only when
   * {@code allowNewKeys} (the user explicitly authorised it). Root, weapon and unrelated joints are untouched; unreachable keys are skipped. Returns null when refused.
   */
  public StudioContactApply.Plan applyContactsToKeys(final java.util.List<Float> positions, final boolean allowNewKeys) {
    final String why = this.contactApplyBlocked();
    if(why != null) {
      this.say("Apply contacts refused: " + why);
      this.notice("Apply contacts refused: " + why);
      return null;
    }
    this.flush();
    final EditorSnapshot before = this.editorSnapshot();
    final StudioContactApply.Plan p = StudioContactApply.run(this.rig, this.ik, this.clip, this.correctionLayer, this.contacts, positions, allowNewKeys, this.limits.isSelected(), this.weapon != null ? this.weapon.handJoint : "RightHand");
    if(p.affected() > 0) {
      this.undo.push(before);
      if(this.undo.size() > 200) {
        this.undo.removeLast();
      }
      this.redo.clear();
      this.lastEditNanos = 0;
      this.unsavedFrameEdits = false;
      this.applyPlayheadPose();
      this.autosave.playFromStart();
    }
    this.say(contactApplySummary(p));
    return p;
  }

  static String contactApplySummary(final StudioContactApply.Plan p) {
    final StringBuilder sb = new StringBuilder("Apply contacts: ");
    sb.append(p.changedExisting().size()).append(" existing key(s) changed, ").append(p.newKeys().size()).append(" new key(s) created");
    if(p.alreadyHeld() > 0) {
      sb.append(", ").append(p.alreadyHeld()).append(" already held the contact");
    }
    if(p.skippedNoKey() > 0) {
      sb.append(", ").append(p.skippedNoKey()).append(" position(s) skipped (no key there)");
    }
    if(p.unreachable() > 0) {
      sb.append(", ").append(p.unreachable()).append(" key(s) left unchanged because the contact cannot be reached");
      if(!p.firstUnreachableReason().isEmpty()) {
        sb.append(" (").append(p.firstUnreachableReason()).append(")");
      }
    }
    return sb.append('.').toString();
  }

  StudioIK contactSolver() {
    return this.ik;
  }

  ComboBox<StudioIK.Limb> contactLimbSelector() {
    return this.ikLimbBox;
  }

  int contactRangeStart() {
    return this.rangeStartSpin.getValue() == null ? 0 : this.rangeStartSpin.getValue();
  }

  int contactRangeEnd() {
    return this.rangeEndSpin.getValue() == null ? 0 : this.rangeEndSpin.getValue();
  }

  String contactStatusText() {
    return this.contactPanel.contactStatusText();
  }

  void refreshContactUi() {
    this.contactPanel.refreshContactUi();
  }

  private void updateContactOverlay(final float k) {
    final boolean plane = this.contacts.showPlane;
    this.contactPlane.setVisible(plane);
    if(plane) {
      this.contactPlane.setTranslateY(-this.contactPlaneHeight() * S);
    }
    for(final StudioContacts.Contact c : this.contacts.all()) {
      final Sphere m = this.contactMarkers[c.limb.ordinal()];
      final boolean show = c.captured && c.locked;
      m.setVisible(show);
      if(show) {
        final Vector3f p = toScene(c.targetWorld);
        final double r = 1.3 * this.unit * k;
        m.setTranslateX(p.x);
        m.setTranslateY(p.y);
        m.setTranslateZ(p.z);
        m.setScaleX(r);
        m.setScaleY(r);
        m.setScaleZ(r);
        m.setMaterial(c.reachable ? this.matContactHeld : this.matIkUnreachable);
      }
    }
  }

  /** The held contacts as one string, for the experience-mode and persistence checks. */
  String contactsFingerprint() {
    final StringBuilder sb = new StringBuilder();
    for(final StudioContacts.Contact c : this.contacts.all()) {
      sb.append(c.limb).append(c.captured).append(c.locked).append(c.targetWorld).append(c.offsetLocal).append(c.offsetSource).append(c.lockOrientation).append(c.orientation).append(';');
    }
    sb.append(this.contacts.planeSet).append(this.contacts.planeHeightM).append(this.contacts.showPlane);
    return sb.toString();
  }

  // ---- Two-handed weapon constraints (Phase 7)

  public StudioWeaponConstraint weaponConstraint() {
    return this.weaponConstraint;
  }

  public void setWeaponConstraintMode(final StudioWeaponConstraint.Mode mode) {
    if(mode == null || this.weaponConstraint.mode == mode) {
      return;
    }
    final String contactWhy = this.weaponModeBlockedByContact(mode);
    if(contactWhy != null) {
      this.say("Weapon mode refused: " + contactWhy);
      this.notice("Weapon mode refused: " + contactWhy);
      this.refreshWeaponConstraintControls();
      return;
    }
    this.forceUndoPoint();
    this.weaponConstraint.mode = mode;
    if(mode == StudioWeaponConstraint.Mode.SINGLE_HAND) {
      this.captureActiveHandRelative();
    }
    this.refreshControls();
    this.updateOverlay();
    this.say("Weapon mode: " + mode.label);
  }

  public void captureWeaponGrip(final boolean primaryGrip) {
    if(this.weapon == null) {
      return;
    }
    this.flush();
    this.forceUndoPoint();
    final StudioWeaponConstraint.Grip g = primaryGrip ? this.weaponConstraint.primary : this.weaponConstraint.secondary;
    final float shiftY = this.frozenShiftY != null ? this.frozenShiftY : this.lastShiftY;
    final Vector3f shift = new Vector3f(this.pose.rootOffset[0], shiftY, this.pose.rootOffset[2]);
    if(this.weaponConstraint.captureGrip(g, this.rig, this.ik, this.pose, shift)) {
      this.refreshControls();
      this.updateOverlay();
      this.say((primaryGrip ? "Captured primary grip (" : "Captured secondary grip (") + g.limb.label + ")");
    }
  }

  public void solveWeaponConstraint() {
    if(this.weapon == null || !this.weaponConstraint.isTwoHandedActive()) {
      return;
    }
    final float shiftY = this.frozenShiftY != null ? this.frozenShiftY : this.lastShiftY;
    final Vector3f shift = new Vector3f(this.pose.rootOffset[0], shiftY, this.pose.rootOffset[2]);
    this.weaponConstraint.solve(this.rig, this.ik, this.pose, shift, this.limits.isSelected());
    this.markDirty();
    this.refreshWeaponConstraintControls();
  }

  public void setWeaponTransform(final float[] posM, final float[] eulerDeg) {
    this.forceUndoPoint();
    System.arraycopy(posM, 0, this.pose.weaponPos, 0, 3);
    System.arraycopy(eulerDeg, 0, this.pose.weaponEuler, 0, 3);
    if(this.weaponConstraint.mode == StudioWeaponConstraint.Mode.TWO_HAND_WEAPON_DRIVEN) {
      this.solveWeaponConstraint();
    } else {
      this.captureActiveHandRelative();
      this.markDirty();
    }
    this.refreshControls();
  }

  public int bakeGripConstraints(final int startKey, final int endKey, final float step) {
    if(this.clip == null || !this.weaponConstraint.isTwoHandedActive()) {
      return 0;
    }
    this.forceUndoPoint();
    final int s = Math.max(0, startKey);
    final int e = Math.min(this.clip.keyframeCount() - 1, endKey);
    int baked = 0;
    final StudioPose work = new StudioPose(this.rig.jointCount);
    final StudioPose nat = new StudioPose(this.rig.jointCount);
    for(float kp = s; kp <= e + 1e-4f; kp += Math.max(0.25f, step)) {
      final float clampedKp = Math.min(e, kp);
      this.clip.sample(clampedKp, nat);
      this.evaluatePreview(PreviewMode.CORRECTED, clampedKp, nat, work, 1.0f);
      final Matrix3f[] rTmp = this.rig.rotations(work.euler);
      final Vector3f[] pTmp = this.clip.skinJointPositions(this.rig, rTmp, clampedKp);
      float shiftY = work.rootOffset[1];
      if(work.ground) {
        final float[] tmpSkin = new float[this.rig.vertexCount * 3];
        this.rig.skin(rTmp, pTmp, tmpSkin, null, this.clip.usesDualQuaternionSkinning());
        float low = Float.MAX_VALUE;
        for(int i = 1; i < tmpSkin.length; i += 3) low = Math.min(low, tmpSkin[i]);
        shiftY = this.restMinY - low;
      }
      this.weaponConstraint.solve(this.rig, this.ik, work, new Vector3f(work.rootOffset[0], shiftY, work.rootOffset[2]), this.limits.isSelected());
      final StudioCorrectionLayer.CorrectiveKeyframe kf = this.correctionLayer.insertOrUpdate(
        clampedKp, StudioKeyCompose.toStored(work, nat, this.fieldRoot()), nat, this.rig, StudioCorrectionLayer.Scope.BODY_AND_WEAPON, BodyRegion.FULL_BODY, -1
      );
      kf.weaponAttachMode = StudioCorrectionLayer.WeaponAttachMode.WORLD;
      if(this.clip.isBattle()) {
        StudioCorrectionLayer.narrowBakedBattleKey(kf, work, nat);   // battle replay: author only what the grip solve changed
      }
      baked++;
    }
    this.applyPlayheadPose();
    this.updateTimelineUi();
    this.say(String.format("Baked %d grip keyframes across keys %d..%d", baked, s, e));
    return baked;
  }

  public void setView(final float yawDegrees, final float pitchDegrees) {
    this.viewportCamera.setView(yawDegrees, pitchDegrees);
  }

  // ---- UI

  @SuppressWarnings("unchecked")
  private void buildUi() {
    this.showSkeleton.setSelected(true);
    this.showModel.setSelected(true);
    this.limits.setSelected(true);
    final ToggleGroup axes = new ToggleGroup();
    this.localAxes.setToggleGroup(axes);
    this.worldAxes.setToggleGroup(axes);
    this.localAxes.setSelected(true);
    final Runnable overlayChanged = () -> {
      this.meshView.setVisible(this.showModel.isSelected());
      this.updateOverlay();
    };
    this.showSkeleton.setOnAction(e -> overlayChanged.run());
    this.showFingers.setOnAction(e -> { this.rebuildTree(); overlayChanged.run(); });
    this.showModel.setOnAction(e -> overlayChanged.run());
    this.showWeapon.setSelected(true);
    this.showWeapon.setOnAction(e -> this.markDirty());
    this.localAxes.setOnAction(e -> this.updateGizmo());
    this.worldAxes.setOnAction(e -> this.updateGizmo());
    this.limits.setOnAction(e -> this.refreshControls());

    this.tree.setShowRoot(true);
    this.tree.setPrefWidth(230);
    this.tree.setCellFactory(tv -> new javafx.scene.control.TreeCell<>() {
      @Override
      protected void updateItem(final Integer item, final boolean empty) {
        super.updateItem(item, empty);
        if(empty || item == null) {
          this.setText(null);
        } else {
          final float[] e = PoseStudioView.this.pose.euler[item];
          final boolean moved = e[0] != 0 || e[1] != 0 || e[2] != 0;
          this.setText(PoseStudioView.this.rig.names[item] + (moved ? "  *" : ""));
        }
      }
    });
    this.tree.getSelectionModel().selectedItemProperty().addListener((o, a, b) -> {
      if(b != null && b.getValue() != this.selected) {
        this.select(b.getValue());
      }
    });
    this.rebuildTree();

    final VBox poseTabBox = new VBox(8);
    poseTabBox.setPadding(new Insets(8));
    final Label title = new Label("LOD Character Studio - " + this.rig.character);
    title.setStyle("-fx-font-weight: bold; -fx-font-size: 14px;");
    this.jointLabel.setStyle("-fx-font-weight: bold;");
    poseTabBox.getChildren().addAll(title, new Label("Click a joint in the view or list, then drag rings or sliders."), this.jointLabel);

    final String[] hints = {"X (bend)", "Y (twist)", "Z (bend)"};
    final VBox rows = new VBox(4);
    for(int k = 0; k < 3; k++) {
      final int axis = k;
      final Slider s = new Slider(-180, 180, 0);
      s.setMinWidth(90);
      s.setPrefWidth(135);
      HBox.setHgrow(s, Priority.ALWAYS);
      final Spinner<Double> sp = new Spinner<>(new SpinnerValueFactory.DoubleSpinnerValueFactory(-180, 180, 0, 1));
      sp.setEditable(true);
      sp.setPrefWidth(78);
      this.sliders[k] = s;
      this.spinners[k] = sp;
      this.axisLabels[k] = new Label(hints[k]);
      this.axisLabels[k].setPrefWidth(72);
      final boolean[] sync = {false};
      s.valueProperty().addListener((o, a, b) -> {
        if(sync[0] || this.suppress) {
          return;
        }
        sync[0] = true;
        sp.getValueFactory().setValue(Math.round(b.doubleValue() * 10) / 10.0);
        sync[0] = false;
        this.fromControls(axis);
      });
      sp.valueProperty().addListener((o, a, b) -> {
        if(sync[0] || this.suppress || b == null) {
          return;
        }
        sync[0] = true;
        s.setValue(b);
        sync[0] = false;
        this.fromControls(axis);
      });
      final HBox row = new HBox(6, this.axisLabels[k], s, sp);
      row.setAlignment(Pos.CENTER_LEFT);
      rows.getChildren().add(row);
    }
    poseTabBox.getChildren().add(rows);

    // pelvis or weapon position (cm) and the floor lock
    this.moveSectionLabel.setStyle("-fx-font-weight: bold;");
    poseTabBox.getChildren().add(this.moveSectionLabel);
    final String[] moveNames = {"Left / right", "Up / down", "Forward / back"};
    final VBox moveRows = new VBox(4);
    for(int k = 0; k < 3; k++) {
      final int axis = k;
      final Slider s = new Slider(-80, 80, 0);
      s.setMinWidth(90);
      s.setPrefWidth(135);
      HBox.setHgrow(s, Priority.ALWAYS);
      final Spinner<Double> sp = new Spinner<>(new SpinnerValueFactory.DoubleSpinnerValueFactory(-80, 80, 0, 1));
      sp.setEditable(true);
      sp.setPrefWidth(78);
      this.moveSliders[k] = s;
      this.moveSpinners[k] = sp;
      final Label l = new Label(moveNames[k]);
      l.setPrefWidth(92);
      final boolean[] sync = {false};
      s.valueProperty().addListener((o, a, b) -> {
        if(sync[0] || this.suppress) {
          return;
        }
        sync[0] = true;
        sp.getValueFactory().setValue(Math.round(b.doubleValue() * 10) / 10.0);
        sync[0] = false;
        this.moveFromControls(axis, b.floatValue());
      });
      sp.valueProperty().addListener((o, a, b) -> {
        if(sync[0] || this.suppress || b == null) {
          return;
        }
        sync[0] = true;
        s.setValue(b);
        sync[0] = false;
        this.moveFromControls(axis, b.floatValue());
      });
      final HBox row = new HBox(6, l, s, sp);
      row.setAlignment(Pos.CENTER_LEFT);
      moveRows.getChildren().add(row);
    }
    this.groundBox.setSelected(true);
    this.groundBox.setWrapText(true);
    this.groundBox.setOnAction(e -> {
      this.forceUndoPoint();
      this.pose.ground = this.groundBox.isSelected();
      this.afterBulkChange(this.pose.ground ? "Feet locked to the floor" : "Floor lock off");
    });
    poseTabBox.getChildren().addAll(moveRows, this.groundBox);

    final Button resetJoint = new Button("Reset joint");
    resetJoint.setOnAction(e -> this.resetSelected());
    final Button resetAll = new Button("Reset all");
    resetAll.setOnAction(e -> this.resetAll());
    final Button undoButton = new Button("Undo");
    undoButton.setOnAction(e -> this.undo());
    final Button redoButton = new Button("Redo");
    redoButton.setOnAction(e -> this.redo());
    poseTabBox.getChildren().addAll(
      new FlowPane(6, 4, resetJoint, resetAll, undoButton, redoButton),
      this.mirror,
      this.limits
    );

    final Button save = new Button("Save Pose");
    save.setTooltip(tip("Save the pose you see now as a single pose file (*.pose.json) that you can import into an animation later. This is NOT your animation project: use Save or Save As for that."));
    save.setOnAction(e -> this.writeFile(this.savedFile, true));
    final Button load = new Button("Load saved pose");
    load.setOnAction(e -> this.loadSaved());
    final Button export = new Button("Export pose copy");
    export.setTooltip(tip("Save a dated copy of the current pose file. Not the animation project and not the file the game reads."));
    export.setOnAction(e -> this.export());
    this.status.setWrapText(true);
    this.tag(export, ExperienceMode.INTERMEDIATE, "pose.export");
    poseTabBox.getChildren().addAll(new FlowPane(6, 4, save, load, export), this.status);

    final ToggleGroup modeGroup = new ToggleGroup();
    this.btnModeFk.setToggleGroup(modeGroup);
    this.btnModeIk.setToggleGroup(modeGroup);
    this.btnModeFk.setSelected(true);
    this.btnModeFk.setOnAction(e -> this.setIkMode(false));
    this.btnModeIk.setOnAction(e -> this.setIkMode(true));

    this.ikLimbBox.getItems().setAll(StudioIK.Limb.values());
    this.ikLimbBox.setValue(StudioIK.Limb.RIGHT_ARM);
    this.ikLimbBox.setOnAction(e -> {
      if(!this.suppress && this.ikMode && this.ikLimbBox.getValue() != null) {
        this.selectIkLimb(this.ikLimbBox.getValue());
      }
    });
    final FlowPane ikTargetRow = new FlowPane(4, 4);
    final String[] ikAxisNames = {"X", "Y", "Z"};
    for(int k = 0; k < 3; k++) {
      final int axis = k;
      final Spinner<Double> sp = new Spinner<>(new SpinnerValueFactory.DoubleSpinnerValueFactory(-250, 250, 0, 1));
      sp.setEditable(true);
      sp.setPrefWidth(72);
      sp.valueProperty().addListener((o, a, b) -> {
        if(this.suppress || b == null || !this.ikMode || this.activeIkLimb == null) {
          return;
        }
        this.forceUndoPoint();
        final float m = b.floatValue() / 100f;
        if(axis == 0) this.ikTargetWorld.x = m;
        else if(axis == 1) this.ikTargetWorld.y = m;
        else this.ikTargetWorld.z = m;
        this.solveIkFromTarget();
      });
      this.ikTargetSpinners[k] = sp;
      ikTargetRow.getChildren().addAll(new Label(ikAxisNames[k] + ":"), sp);
    }
    this.tag(ikTargetRow, ExperienceMode.INTERMEDIATE, "ik.target");
    this.tag(this.ikMaintainOrientBox, ExperienceMode.INTERMEDIATE, "ik.orientation");
    this.tag(this.ikInfoLabel, ExperienceMode.ADVANCED, "ik.info");
    this.ikMaintainOrientBox.setOnAction(e -> this.setIkMaintainOrientation(this.ikMaintainOrientBox.isSelected()));
    this.ikPoleSlider.setMinWidth(90);
    this.ikPoleSlider.setPrefWidth(135);
    HBox.setHgrow(this.ikPoleSlider, Priority.ALWAYS);
    this.ikPoleSlider.valueProperty().addListener((o, a, b) -> {
      if(!this.suppress && this.ikMode && this.activeIkLimb != null) {
        this.setIkPoleRollDegrees(b.floatValue());
      }
    });
    final Button flipPole = new Button("Flip");
    flipPole.setOnAction(e -> {
      final float next = ((this.ikPoleRollDeg + 180f + 180f) % 360f) - 180f;
      this.ikPoleSlider.setValue(next);
    });
    final Button resetIkBtn = new Button("Reset Target");
    resetIkBtn.setOnAction(e -> this.resetIkTarget());
    this.ikInfoLabel.setWrapText(true);
    this.ikReachLabel.setWrapText(true);
    this.ikPanel.setStyle("-fx-background-color: #eef1f5; -fx-padding: 8; -fx-border-color: #c5ccd6; -fx-border-radius: 3;");
    final HBox poleRow = new HBox(6, new Label("Elbow/Knee:"), this.ikPoleSlider, flipPole);
    this.tag(poleRow, ExperienceMode.INTERMEDIATE, "ik.elbow");
    this.ikPanel.getChildren().addAll(
      new FlowPane(6, 4, this.ikTargetLabel, this.ikLimbBox, resetIkBtn),
      ikTargetRow,
      this.ikMaintainOrientBox,
      poleRow,
      this.ikInfoLabel,
      this.ikReachLabel
    );
    // In Rotate joints the drag-only controls are greyed out and the panel says how to switch. Plant Foot and Anchor Hand stay usable.
    for(final javafx.scene.Node dragOnly : new javafx.scene.Node[] {ikTargetRow, this.ikMaintainOrientBox, poleRow, resetIkBtn}) {
      dragOnly.disableProperty().bind(this.btnModeFk.selectedProperty());
    }
    final Label switchHint = new Label("To drag a hand or foot, switch to 'Move hands and feet'. The greyed controls work only there.");
    switchHint.setWrapText(true);
    switchHint.setStyle("-fx-text-fill: #7a3e00; -fx-font-size: 13px; -fx-font-weight: bold;");
    final Button switchToIk = new Button("Switch to Move hands and feet");
    switchToIk.setOnAction(e -> this.setIkMode(true));
    final VBox switchBox = new VBox(4, switchHint, switchToIk);
    switchBox.managedProperty().bind(this.btnModeFk.selectedProperty());
    switchBox.visibleProperty().bind(switchBox.managedProperty());
    this.ikPanel.getChildren().addFirst(switchBox);
    final VBox ikTabBox = new VBox(8, this.ikIntroLabel, this.ikPanel, this.contactPanel.buildContactSection());
    ikTabBox.setPadding(new Insets(8));

    final VBox weaponTabBox = new VBox(8);
    weaponTabBox.setPadding(new Insets(8));
    if(this.weapon != null) {
      final Button selectWeapon = new Button("Select weapon");
      selectWeapon.setOnAction(e -> this.select(WEAPON));
      final Button snapRight = this.btnSnapPrimary;
      snapRight.setOnAction(e -> this.snapWeaponToHand(this.weapon.handJoint, this.weapon.handPoint));
      final Button snapLeft = this.btnSnapSecondary;
      snapLeft.setOnAction(e -> this.snapWeaponToHand(this.weapon.handJoint2, this.weapon.handPoint2));
      final Button aimTwo = new Button("Aim Left -> Right");
      aimTwo.setOnAction(e -> this.aimWeaponTwoHand());
      this.tag(aimTwo, ExperienceMode.INTERMEDIATE, "weapon.aim");
      weaponTabBox.getChildren().add(new FlowPane(6, 4, new Label("Weapon (" + this.weapon.name + "):"), selectWeapon, snapRight, snapLeft, aimTwo));

      // Two-handed weapon constraint panel (Phase 7)
      this.weaponConstraintModeBox.getItems().setAll(StudioWeaponConstraint.Mode.values());
      this.weaponConstraintModeBox.setValue(this.weaponConstraint.mode);
      this.weaponConstraintModeBox.setTooltip(tip("Hand Driven: primary hand drives weapon & secondary arm follows via IK.\nWeapon Driven: weapon drives both hands via IK."));
      this.weaponConstraintModeBox.setOnAction(e -> {
        if(!this.suppress && this.weaponConstraintModeBox.getValue() != null) {
          this.setWeaponConstraintMode(this.weaponConstraintModeBox.getValue());
        }
      });

      this.primaryHandBox.getItems().setAll(StudioIK.Limb.RIGHT_ARM, StudioIK.Limb.LEFT_ARM);
      this.primaryHandBox.setValue(this.weaponConstraint.primary.limb);
      this.primaryHandBox.setOnAction(e -> {
        if(!this.suppress && this.primaryHandBox.getValue() != null) {
          this.weaponConstraint.setPrimaryLimb(this.primaryHandBox.getValue());
          this.refreshWeaponConstraintControls();
        }
      });
      this.secondaryHandBox.getItems().setAll(StudioIK.Limb.LEFT_ARM, StudioIK.Limb.RIGHT_ARM);
      this.secondaryHandBox.setValue(this.weaponConstraint.secondary.limb);
      this.secondaryHandBox.setOnAction(e -> {
        if(!this.suppress && this.secondaryHandBox.getValue() != null) {
          this.weaponConstraint.setSecondaryLimb(this.secondaryHandBox.getValue());
          this.refreshWeaponConstraintControls();
        }
      });

      final Button capPri = new Button("Capture 1st");
      capPri.setOnAction(e -> this.captureWeaponGrip(true));
      final Button capSec = new Button("Capture 2nd");
      capSec.setOnAction(e -> this.captureWeaponGrip(false));
      final Button selPri = new Button("Hand");
      selPri.setOnAction(e -> { final var c = this.ik.chain(this.weaponConstraint.primary.limb); if(c != null) this.select(c.end); });
      final Button selSec = new Button("Hand");
      selSec.setOnAction(e -> { final var c = this.ik.chain(this.weaponConstraint.secondary.limb); if(c != null) this.select(c.end); });
      final Button rstPri = new Button("Reset");
      rstPri.setOnAction(e -> { this.forceUndoPoint(); this.weaponConstraint.primary.reset(); this.refreshWeaponConstraintControls(); this.updateOverlay(); });
      final Button rstSec = new Button("Reset");
      rstSec.setOnAction(e -> { this.forceUndoPoint(); this.weaponConstraint.secondary.reset(); this.refreshWeaponConstraintControls(); this.updateOverlay(); });

      this.lockPrimaryBox.setOnAction(e -> { if(!this.suppress) { this.forceUndoPoint(); this.weaponConstraint.primary.locked = this.lockPrimaryBox.isSelected(); this.updateOverlay(); }});
      this.lockSecondaryBox.setOnAction(e -> { if(!this.suppress) { this.forceUndoPoint(); this.weaponConstraint.secondary.locked = this.lockSecondaryBox.isSelected(); this.updateOverlay(); }});
      this.orientPrimaryBox.setSelected(true);
      this.orientPrimaryBox.setOnAction(e -> { if(!this.suppress) { this.forceUndoPoint(); this.weaponConstraint.primary.maintainOrientation = this.orientPrimaryBox.isSelected(); if(this.weaponConstraint.mode == StudioWeaponConstraint.Mode.TWO_HAND_WEAPON_DRIVEN) this.solveWeaponConstraint(); }});
      this.orientSecondaryBox.setSelected(true);
      this.orientSecondaryBox.setOnAction(e -> { if(!this.suppress) { this.forceUndoPoint(); this.weaponConstraint.secondary.maintainOrientation = this.orientSecondaryBox.isSelected(); if(this.weaponConstraint.isTwoHandedActive()) this.solveWeaponConstraint(); }});

      final VBox gripPanel = new VBox(5,
        new FlowPane(4, 4, new Label("Constraint:"), this.weaponConstraintModeBox),
        new FlowPane(4, 4, new Label("1st:"), this.primaryHandBox, capPri, selPri, rstPri),
        new FlowPane(6, 4, this.lockPrimaryBox, this.orientPrimaryBox, this.primaryErrLabel),
        new FlowPane(4, 4, new Label("2nd:"), this.secondaryHandBox, capSec, selSec, rstSec),
        new FlowPane(6, 4, this.lockSecondaryBox, this.orientSecondaryBox, this.secondaryErrLabel)
      );
      gripPanel.setStyle("-fx-background-color: #eef1f5; -fx-padding: 6; -fx-border-color: #c5ccd6; -fx-border-radius: 3;");
      this.tag(gripPanel, ExperienceMode.INTERMEDIATE, "weapon.grips");
      weaponTabBox.getChildren().add(gripPanel);
    } else {
      weaponTabBox.getChildren().add(new Label("No weapon loaded for this character."));
    }
    if(this.weapon != null && this.weapon.imported) {
      this.weaponImportUi = new WeaponImportUi(this, this.weapon);
      weaponTabBox.getChildren().add(0, this.weaponImportUi.build());
    } else {
      final Button importWeapon = new Button("Import Custom Weapon...");
      importWeapon.setTooltip(tip("Preview a textured .glb and install the saved revision from the Weapon tab."));
      importWeapon.setOnAction(e -> WeaponImportUi.showImportDialog(this));
      weaponTabBox.getChildren().add(importWeapon);
    }

    final VBox displayTabBox = new VBox(8);
    displayTabBox.setPadding(new Insets(8));
    final FlowPane showPane = this.weapon != null
      ? new FlowPane(8, 4, this.showModel, this.showSkeleton, this.showFingers, this.showWeapon)
      : new FlowPane(8, 4, this.showModel, this.showSkeleton, this.showFingers);
    final FlowPane views = new FlowPane(6, 4);
    views.getChildren().add(new Label("Camera:"));
    final String[] names = {"Front", "Back", "Left", "Right", "Top"};
    final float[][] angles = {{0, 7}, {180, 7}, {90, 7}, {-90, 7}, {0, 85}};
    for(int i = 0; i < names.length; i++) {
      final float[] a = angles[i];
      final Button b = new Button(names[i]);
      b.setOnAction(e -> this.setView(a[0], a[1]));
      views.getChildren().add(b);
    }
    final HBox gizmoRow = new HBox(10, new Label("Gizmo:"), this.localAxes, this.worldAxes);
    this.tag(gizmoRow, ExperienceMode.ADVANCED, "display.gizmo");
    this.tag(this.showFingers, ExperienceMode.INTERMEDIATE, "display.fingers");
    displayTabBox.getChildren().addAll(
      new Label("Visibility:"), showPane,
      gizmoRow,
      views
    );

    final VBox battleTabBox = this.battlePanel.build();

    this.inspectorTabs.setTabClosingPolicy(TabPane.TabClosingPolicy.UNAVAILABLE);
    this.inspectorTabs.setMinWidth(0);
    this.inspectorTabs.setPrefWidth(340);
    this.inspectorTabs.setAccessibleText("LOD Character Studio inspector");
    this.inspectorTabs.getSelectionModel().selectedItemProperty().addListener((o, a, b) -> {
      this.updateGuidePanel();
      if(this.packagePanel != null && b != null && b.getUserData() == InspectorTab.PACKAGE) {
        this.packagePanel.shown();
      }
    });
    this.addInspectorTab(InspectorTab.POSE, "Pose", poseTabBox);
    this.addInspectorTab(InspectorTab.IK, "IK", ikTabBox);
    this.addInspectorTab(InspectorTab.WEAPON, "Weapon", weaponTabBox);
    this.addInspectorTab(InspectorTab.BATTLE, "Battle", battleTabBox);
    this.addInspectorTab(InspectorTab.DISPLAY, "Display", displayTabBox);
    this.addInspectorTab(InspectorTab.LIVE_GAME, "Live Game", this.liveGame.buildLiveTab());
    if(this.rig.imported) {
      this.importedPanel = new ImportedCharacterPanel(this, this.rig);
      this.addInspectorTab(InspectorTab.IMPORTED, "Imported Character", this.importedPanel.build());
      this.diagnosticsPanel = new StudioDiagnosticsPanel(this, this.rig);
      this.addInspectorTab(InspectorTab.DIAGNOSTICS, "Diagnostics", this.diagnosticsPanel.build());
      this.packagePanel = new StudioPackagePanel(this, this.rig);   // Phase 12C
      this.addInspectorTab(InspectorTab.PACKAGE, "Package", this.packagePanel.build());
    }
    this.inspectorTabs.getTabs().setAll(this.inspectorTabList.values());
    this.selectInspectorTab(this.importedPanel == null ? InspectorTab.POSE : InspectorTab.IMPORTED);

    this.tree.setMinWidth(0);
    this.buildPartsList();
    final Label skeletonLabel = new Label("Skeleton");
    final Label partsLabel = new Label("Body part");
    this.tag(skeletonLabel, ExperienceMode.INTERMEDIATE, "left.skeletonLabel");
    this.tag(this.tree, ExperienceMode.INTERMEDIATE, "left.skeleton");
    this.rule("left.partsLabel", partsLabel, () -> this.mode == ExperienceMode.BEGINNER);
    this.rule("left.parts", this.partsList, () -> this.mode == ExperienceMode.BEGINNER);
    final VBox leftPane = new VBox(4, skeletonLabel, partsLabel, this.partsList, this.tree);
    leftPane.setPadding(new Insets(6));
    leftPane.setMinWidth(0);
    leftPane.setPrefWidth(220);
    VBox.setVgrow(this.tree, Priority.ALWAYS);
    VBox.setVgrow(this.partsList, Priority.ALWAYS);

    this.viewPane.setMinSize(160, 140);
    this.viewPane.setFocusTraversable(true); // so Ctrl+Z / Ctrl+S work after clicking in the view

    // The latest status message, over the 3D view so it can be read whichever inspector tab is open. It takes no layout space.
    final Label statusBar = new Label();
    statusBar.setId("studio-status-bar");
    statusBar.getStyleClass().add("studio-status-bar");
    statusBar.textProperty().bind(this.status.textProperty());
    statusBar.setVisible(false);
    // shown for a while after each new message, then out of the way of the character
    final javafx.animation.PauseTransition statusTimer = new javafx.animation.PauseTransition(javafx.util.Duration.seconds(9));
    statusTimer.setOnFinished(e -> statusBar.setVisible(false));
    this.status.textProperty().addListener((o, a, b) -> {
      statusBar.setVisible(b != null && !b.isEmpty());
      statusTimer.playFromStart();
      if(b != null && !b.isEmpty()) {
        this.recentMessages.addFirst(java.time.LocalTime.now().format(java.time.format.DateTimeFormatter.ofPattern("HH:mm:ss")) + "  " + b);
        while(this.recentMessages.size() > 100) {
          this.recentMessages.removeLast();
        }
      }
    });
    statusBar.setWrapText(true);
    statusBar.setMouseTransparent(true);
    statusBar.setViewOrder(-1);
    statusBar.maxWidthProperty().bind(this.viewPane.widthProperty());
    statusBar.prefWidthProperty().bind(this.viewPane.widthProperty());
    statusBar.layoutYProperty().bind(this.viewPane.heightProperty().subtract(statusBar.heightProperty()));
    this.viewPane.getChildren().add(statusBar);


    this.buildGuidePanel();
    this.inspectorTabs.getStyleClass().add("studio-inspector");
    this.inspectorTabs.setFocusTraversable(false);
    this.inspectorBox.getChildren().setAll(this.guideBox, new InspectorTabBar(this.inspectorTabs), this.inspectorTabs);
    VBox.setVgrow(this.inspectorTabs, Priority.ALWAYS);
    // The expanded inspector is never narrower than its tab rows, so no tab can be cut off.
    this.inspectorBox.setMinWidth(javafx.scene.layout.Region.USE_COMPUTED_SIZE);
    this.inspectorBox.setPrefWidth(340);
    this.root.getStylesheets().add(java.util.Objects.requireNonNull(PoseStudioView.class.getResource("studio.css"), "studio.css").toExternalForm());
    this.windowLayout.installHorizontal(leftPane, this.viewPane, this.inspectorBox);

    this.windowLayout.installTimeline(this.buildTimelinePanel());

    final Button quickUndo = new Button("Undo");
    quickUndo.setOnAction(e -> this.undo());
    final Button quickRedo = new Button("Redo");
    quickRedo.setOnAction(e -> this.redo());
    final Button quickReset = new Button("Reset Pose");
    quickReset.setOnAction(e -> this.resetAll());
    this.windowLayout.installPanelToggles(this.root);
    this.modeBox.getItems().setAll(ExperienceMode.values());
    this.modeBox.setValue(this.mode);
    this.modeBox.setTooltip(tip("How much of the editor you see. Beginner: the essentials. Intermediate: everything for animation corrections. Advanced: the full toolset with technical names. Switching never changes your pose, keys, undo history or settings, and your choice is remembered."));
    this.modeBox.setOnAction(e -> { if(this.modeBox.getValue() != null && this.modeBox.getValue() != this.mode) { this.setExperienceMode(this.modeBox.getValue()); } });
    final javafx.scene.control.MenuButton guideMenu = this.buildGuideMenuButton();
    final javafx.scene.control.MenuButton helpMenu = this.buildHelpMenuButton();
    quickUndo.setTooltip(tip("Undo the last change (Ctrl+Z)."));
    quickRedo.setTooltip(tip("Redo the change you just undid (Ctrl+Y)."));
    quickReset.setTooltip(tip("Put the whole pose back to the original for this frame. You can undo it."));
    final Label modeLabel = new Label("Mode:");
    final Label levelLabel = new Label("View:");
    final Button quickImport = new Button("Import Character…");
    quickImport.setId("quick-import-character");
    quickImport.setTooltip(tip("Bring your own .glb character into the game: choose the file, check its skeleton, calibrate and connect the original animations."));
    quickImport.setOnAction(e -> CharacterImportUi.showImportDialog(this));
    final Button quickPackage = new Button("Package…");
    quickPackage.setId("quick-package");
    quickPackage.getStyleClass().add("primary-action");
    quickPackage.setTooltip(tip("Build this imported character into a package and activate it for the game."));
    quickPackage.setOnAction(e -> this.showPackageTab());
    showNode(quickPackage, this.rig.imported);
    final FlowPane quickBar = new FlowPane(4, 4,
      levelLabel, this.modeBox, new Label("|"), modeLabel, this.btnModeFk, this.btnModeIk,
      guideMenu, quickUndo, quickRedo, quickReset, helpMenu
    );
    this.windowLayout.addPanelButtons(quickBar);
    quickBar.getStyleClass().add("quick-bar");
    quickBar.setPadding(new Insets(4, 6, 4, 6));
    quickBar.setStyle("-fx-background-color: #e8ecf2; -fx-border-color: #c5ccd6; -fx-border-width: 0 0 1 0;");

    // The character workflow sits at the right end of the menu row: always visible, and no extra toolbar height.
    this.menuBar = this.buildMenuBar();
    HBox.setHgrow(this.menuBar, Priority.ALWAYS);
    final HBox workflow = new HBox(4, quickImport, quickPackage);
    workflow.setAlignment(Pos.CENTER_RIGHT);
    workflow.setPadding(new Insets(1, 6, 1, 6));
    workflow.getStyleClass().add("quick-bar");
    final HBox menuRow = new HBox(this.menuBar, workflow);
    menuRow.getStyleClass().add("menu-row");
    final VBox topBox = new VBox(menuRow, quickBar);
    this.root.setTop(topBox);
    this.root.setCenter(this.windowLayout.content());
    this.root.setOnKeyPressed(e -> {
      if(this.liveGame.isObserving()) {
        if(e.getCode() == KeyCode.ESCAPE) {
          this.setObserving(false);
          e.consume();
        } else if(e.getCode() == KeyCode.F1) {
          this.editorHelp.show("live-game");
          e.consume();
        }
        return;
      }
      if(e.getCode() == KeyCode.SPACE && !(e.getTarget() instanceof TextInputControl) && this.clip != null) {
        this.setPlaying(!this.playing);
        e.consume();
      } else if(e.getCode() == KeyCode.K && !e.isControlDown() && !(e.getTarget() instanceof TextInputControl) && this.clip != null) {
        this.insertOrUpdateCorrectiveKey();
        e.consume();
      } else if(e.isControlDown() && e.getCode() == KeyCode.Z) {
        if(e.isShiftDown()) {
          this.redo();
        } else {
          this.undo();
        }
      } else if(e.isControlDown() && e.getCode() == KeyCode.Y) {
        this.redo();
      } else if(e.isControlDown() && e.getCode() == KeyCode.S) {
        if(this.clip != null) {
          if(e.isShiftDown()) {
            this.saveProjectAs();
          } else {
            this.saveProject();
          }
        } else {
          this.writeFile(this.savedFile, true);
        }
        e.consume();
      } else if(e.getCode() == KeyCode.F1) {
        this.editorHelp.show(this.contextHelpTopic());
        e.consume();
      } else if(this.clip != null && this.handleTimelineShortcut(e)) {
        e.consume();
      }
    });
  }

  /** True while the keyboard focus is in a control that uses these keys itself (text fields, spinners, drop-downs, sliders, the joint tree). */
  private static boolean focusInEditor(final javafx.scene.input.KeyEvent e) {
    return e.getTarget() instanceof TextInputControl || e.getTarget() instanceof javafx.scene.control.ComboBoxBase<?>
      || e.getTarget() instanceof Spinner<?> || e.getTarget() instanceof Slider || e.getTarget() instanceof TreeView<?>;
  }

  /**
   * Phase 9 timeline shortcuts (none of them is used by the earlier controls): Ctrl+A select all keys, Ctrl+C copy, Ctrl+V paste at the playhead, Ctrl+D duplicate, Ctrl+I import pose, Delete delete selected,
   * Esc clear selection, Alt+Left/Right nudge selected keys (Shift: whole key), Left/Right step a frame, Home/End jump to the playback range ends, Ctrl+Left/Right previous/next corrective key,
   * +/- timeline zoom, 0 zoom to fit (or to the selection), F zoom to the selection.
   */
  boolean handleTimelineShortcut(final javafx.scene.input.KeyEvent e) {
    if(focusInEditor(e)) {
      return false;
    }
    final KeyCode c = e.getCode();
    if(e.isControlDown() && !e.isAltDown()) {
      switch(c) {
        case A -> { this.selectAllKeys(); return true; }
        case C -> { this.copySelectedKeys(); return true; }
        case V -> { this.pasteKeys(); return true; }
        case D -> { this.duplicateCorrectiveKeyDialog(); return true; }
        case I -> { this.importPoseDialog(); return true; }
        case LEFT -> { this.stepCorrectiveKey(-1); return true; }
        case RIGHT -> { this.stepCorrectiveKey(1); return true; }
        default -> { return false; }
      }
    }
    if(e.isAltDown() && !e.isControlDown() && (c == KeyCode.LEFT || c == KeyCode.RIGHT)) {
      this.moveSelectedKeys((c == KeyCode.LEFT ? -1f : 1f) * (e.isShiftDown() ? 1f : 0.5f));
      return true;
    }
    if(e.isControlDown() || e.isAltDown()) {
      return false;
    }
    switch(c) {
      case DELETE, BACK_SPACE -> { this.deleteSelectedKeys(); return true; }
      case ESCAPE -> { this.clearKeySelection(); return true; }
      case LEFT -> { this.setPlaying(false); this.stepFrame(-1); return true; }
      case RIGHT -> { this.setPlaying(false); this.stepFrame(1); return true; }
      case HOME -> { this.setPlaying(false); this.setPlayheadKeyPos(this.rangeStart()); return true; }
      case END -> { this.setPlaying(false); this.setPlayheadKeyPos(this.rangeEnd()); return true; }
      case PLUS, ADD, EQUALS -> { this.timelineTrack.zoom().setValue(Math.min(this.timelineTrack.zoom().getMax(), this.timelineTrack.zoom().getValue() * 1.25)); return true; }
      case MINUS, SUBTRACT -> { this.timelineTrack.zoom().setValue(Math.max(this.timelineTrack.zoom().getMin(), this.timelineTrack.zoom().getValue() * 0.8)); return true; }
      case DIGIT0, NUMPAD0, F -> { this.zoomToSelectionOrFit(); return true; }
      default -> { return false; }
    }
  }

  /** Moves the playhead to the previous or next corrective key. */
  public void stepCorrectiveKey(final int dir) {
    if(this.clip == null || this.correctionLayer.keyframes.isEmpty()) {
      return;
    }
    this.correctionLayer.sort();
    StudioCorrectionLayer.CorrectiveKeyframe pick = null;
    for(final StudioCorrectionLayer.CorrectiveKeyframe kf : this.correctionLayer.keyframes) {
      if(dir > 0 && kf.keyPos > this.playheadKeyPos + StudioKeyOps.COLLISION) {
        pick = kf;
        break;
      }
      if(dir < 0 && kf.keyPos < this.playheadKeyPos - StudioKeyOps.COLLISION) {
        pick = kf;
      }
    }
    if(pick != null) {
      this.setPlaying(false);
      this.setPlayheadKeyPos(pick.keyPos);
    }
  }

  private StudioWindowLayout.Timeline buildTimelinePanel() {
    this.btnFirst.setTooltip(tip("Stop and return to the start of the playback range"));
    this.btnFirst.setOnAction(e -> { this.setPlaying(false); this.setPlayheadKeyPos(this.rangeStart()); });
    this.btnPrevKey.setTooltip(tip("Previous native keyframe"));
    this.btnPrevKey.setOnAction(e -> { this.setPlaying(false); this.stepKeyframe(-1); });
    this.btnPrevFrame.setTooltip(tip("Previous frame (1 native playback tick)"));
    this.btnPrevFrame.setOnAction(e -> { this.setPlaying(false); this.stepFrame(-1); });
    this.btnPlay.setPrefWidth(64);
    this.btnPlay.setTooltip(tip("Play or pause animation (Space)"));
    this.btnPlay.setOnAction(e -> this.setPlaying(!this.playing));
    this.btnNextFrame.setTooltip(tip("Next frame (1 native playback tick)"));
    this.btnNextFrame.setOnAction(e -> { this.setPlaying(false); this.stepFrame(1); });
    this.btnNextKey.setTooltip(tip("Next native keyframe"));
    this.btnNextKey.setOnAction(e -> { this.setPlaying(false); this.stepKeyframe(1); });
    this.btnLast.setTooltip(tip("Jump to end of playback range"));
    this.btnLast.setOnAction(e -> {
      if(this.clip != null) {
        this.setPlaying(false);
        this.setPlayheadKeyPos(this.rangeEnd());
      }
    });
    this.speedBox.getItems().addAll("0.25x", "0.5x", "1x", "2x");
    this.speedBox.setValue("1x");
    this.speedBox.setOnAction(e -> {
      final String v = this.speedBox.getValue();
      if(v != null && v.endsWith("x")) {
        this.playbackSpeed = Double.parseDouble(v.substring(0, v.length() - 1));
      }
    });

    this.rangeStartSpin.setPrefWidth(62);
    this.rangeEndSpin.setPrefWidth(62);
    this.rangeStartSpin.setTooltip(tip("Playback range start keyframe"));
    this.rangeEndSpin.setTooltip(tip("Playback range end keyframe"));
    this.rangeStartSpin.valueProperty().addListener((o, a, b) -> {
      if(b != null && this.rangeEndSpin.getValue() != null && b > this.rangeEndSpin.getValue()) {
        this.rangeEndSpin.getValueFactory().setValue(b);
      }
      this.timelineTrack.redraw();
    });
    this.rangeEndSpin.valueProperty().addListener((o, a, b) -> {
      if(b != null && this.rangeStartSpin.getValue() != null && b < this.rangeStartSpin.getValue()) {
        this.rangeStartSpin.getValueFactory().setValue(b);
      }
      this.timelineTrack.redraw();
    });

    this.timelineTrack.configureZoom();

    this.timeLabel.setStyle("-fx-font-weight: bold; -fx-text-fill: #e6edf3;");
    this.provenanceLabel.setStyle("-fx-font-size: 11px; -fx-text-fill: #9aa5b4;");
    this.unsavedLabel.setStyle("-fx-font-weight: bold; -fx-text-fill: #ff9a2e;");
    this.btnLoadAnim.setOnAction(e -> this.chooseAndLoadClip());
    this.btnSaveAnim.setTooltip(tip("Save the project to the file it was loaded from or last saved to (Ctrl+S). Use Save As the first time."));
    this.btnSaveAnim.setOnAction(e -> this.saveProject());
    this.btnLoadProject.setTooltip(tip("Load Animation Project (*.animproj.json)"));
    this.btnLoadProject.setOnAction(e -> this.projectDialogs.chooseAndLoadProject());
    this.btnExportCorr.setText("Export Correction...");
    this.btnExportCorr.setTooltip(tip("Export the corrective keys as an Animation Correction (*.animcorr.json): choose the destination, existing files are never overwritten without confirmation"));
    this.btnExportCorr.setOnAction(e -> this.projectDialogs.exportCorrectionFile());
    this.btnSaveAs.setTooltip(tip("Save the project to a new file and continue working in it (Ctrl+Shift+S)."));
    this.btnSaveAs.setOnAction(e -> this.saveProjectAs());
    this.btnResetNative.setText("Clear All Keys");
    this.btnResetNative.setTooltip(tip("Delete every corrective key. The loaded baseline (Native or Production) stays loaded and is what you see afterwards; it does not switch to Native"));
    this.btnResetNative.setOnAction(e -> this.confirmResetToNative());

    this.weaponModeBox.getItems().setAll(StudioCorrectionLayer.WeaponAttachMode.values());
    this.weaponModeBox.setValue(StudioCorrectionLayer.WeaponAttachMode.HAND_RELATIVE);
    this.weaponModeBox.setTooltip(tip("Weapon attachment mode for corrective keyframes"));
    this.weaponModeBox.setOnAction(e -> {
      if(this.weaponModeBox.getValue() == StudioCorrectionLayer.WeaponAttachMode.HAND_RELATIVE) {
        this.captureActiveHandRelative();
      }
    });

    final HBox fileGroup = new HBox(4, this.btnLoadAnim, this.btnLoadProject, this.btnSaveAnim, this.btnSaveAs, this.btnExportCorr);
    fileGroup.setAlignment(Pos.CENTER_LEFT);
    // Phase 9.1: the secondary playback controls live in their own row (always shown in Advanced, behind 'More timeline options' in Intermediate, hidden in Beginner)
    final FlowPane moreRow = new FlowPane(6, 4,
      new Label("Speed:"), this.speedBox,
      new Label("Range:"), this.rangeStartSpin, new Label("-"), this.rangeEndSpin,
      new Label("Zoom:"), this.timelineTrack.zoom(), this.holdPoseBox,
      new Label("Weapon mode"), this.weaponModeBox, this.btnResetNative
    );
    moreRow.setAlignment(Pos.CENTER_LEFT);
    this.btnTimelineMore.setAccessibleText("More timeline options");
    this.btnTimelineMore.setStyle("-fx-font-weight: bold;");
    this.btnTimelineMore.textProperty().bind(javafx.beans.binding.Bindings.when(this.btnTimelineMore.selectedProperty())
      .then("▾ More timeline options").otherwise("▸ More timeline options"));
    this.btnTimelineMore.setTooltip(tip("Show speed, playback range, zoom and advanced key controls."));
    this.btnTimelineMore.setOnAction(e -> this.applyExperienceMode());
    this.modeNodes.put("timeline.loadProject", this.btnLoadProject);
    this.tag(this.btnSaveAs, ExperienceMode.BEGINNER, "timeline.saveAs");
    this.modeNodes.put("timeline.export", this.btnExportCorr);
    this.modeNodes.put("timeline.saveProject", this.btnSaveAnim);
    this.rule("timeline.more", this.btnTimelineMore, () -> this.mode == ExperienceMode.INTERMEDIATE);
    this.rule("timeline.moreRow", moreRow, () -> this.mode == ExperienceMode.ADVANCED || (this.mode == ExperienceMode.INTERMEDIATE && this.btnTimelineMore.isSelected()));

    // M2 editing & preview mode row
    this.btnInsertKey.setTooltip(tip("Insert or update a corrective keyframe at the playhead (K)"));
    this.btnInsertKey.setOnAction(e -> this.insertOrUpdateCorrectiveKey());
    this.btnDeleteKey.setTooltip(tip("Delete the selected corrective keys (or the key at the playhead when none is selected) (Delete)"));
    this.btnDeleteKey.setOnAction(e -> this.deleteSelectedKeys());
    this.btnCopyKey.setTooltip(tip("Copy the selected corrective keys (or the key at the playhead) (Ctrl+C)"));
    this.btnCopyKey.setOnAction(e -> this.copySelectedKeys());
    this.btnPasteKey.setTooltip(tip("Paste the copied keys with the earliest on the playhead; refuses when a key is already there (Ctrl+V)"));
    this.btnPasteKey.setOnAction(e -> this.pasteKeys());
    this.btnDupKey.setTooltip(tip("Duplicate the selected keys shifted by an offset (Ctrl+D)"));
    this.btnDupKey.setOnAction(e -> this.duplicateCorrectiveKeyDialog());
    this.btnMoveKeys.setTooltip(tip("Move the selected keys by an offset, keeping their spacing (Alt+Left / Alt+Right nudge by half a key, Shift+Alt by a key)"));
    this.btnMoveKeys.setOnAction(e -> this.moveKeysDialog());
    this.btnImportPose.setTooltip(tip("Import a saved *.pose.json as a corrective key at the playhead, limited to the selected Scope (Ctrl+I)"));
    this.btnImportPose.setOnAction(e -> this.importPoseDialog());
    this.btnAdjust.setOnAction(e -> this.adjustDialog());
    this.noticeLabel.setVisible(false);
    this.noticeLabel.setManaged(false);
    this.noticeLabel.setWrapText(true);
    this.noticeLabel.setMinHeight(javafx.scene.layout.Region.USE_PREF_SIZE);
    this.provenanceLabel.setWrapText(true);
    this.provenanceLabel.setMinHeight(javafx.scene.layout.Region.USE_PREF_SIZE);
    this.unsavedLabel.setWrapText(true);
    this.btnReturnToDraft.setTooltip(tip("Jump back to the exact fractional playhead position of the retained frame draft and restore its editable pose."));
    this.btnReturnToDraft.setOnAction(e -> this.returnToRetainedDraft());
    this.btnDiscardDraft.setTooltip(tip("Discard the unsaved frame draft and return to the loaded animation pose."));
    this.btnDiscardDraft.setOnAction(e -> this.discardFrameDraft());
    this.draftBar.setAlignment(Pos.CENTER_LEFT);
    this.draftBar.getChildren().setAll(this.unsavedLabel, this.btnReturnToDraft, this.btnDiscardDraft);
    this.draftBar.managedProperty().bind(this.unsavedLabel.textProperty().isNotEmpty());
    this.draftBar.visibleProperty().bind(this.draftBar.managedProperty());
    showNode(this.btnReturnToDraft, false);
    showNode(this.btnDiscardDraft, false);
    this.noticeTimer.setOnFinished(e -> { this.noticeLabel.setVisible(false); this.noticeLabel.setManaged(false); });
    this.selectionLabel.setStyle("-fx-font-weight: bold; -fx-text-fill: #e879f9;");
    this.selectionLabel.setTooltip(tip("How many of your own (corrective) keys are selected. Click a key to select it, Ctrl+click to add or remove one, Shift+click to select everything in between. The cyan line is the playhead, not a selection."));
    this.btnResetFrame.setText("Clear Frame Key");
    this.btnResetFrame.setTooltip(tip("Delete the corrective key at the playhead (and discard unkeyed edits). The frame returns to the loaded baseline (Native or Production), not to Native"));
    this.btnResetFrame.setOnAction(e -> this.resetFrameToNative());
    this.btnBakeGrips.setTooltip(tip("Bake two-handed weapon grip constraints across the playback range into standard corrective keyframes"));
    this.btnBakeGrips.setOnAction(e -> {
      if(this.clip == null || !this.weaponConstraint.isTwoHandedActive()) {
        this.say("Enable a Two-Hand Grip mode with a loaded animation before baking");
        return;
      }
      final int s = this.rangeStart();
      final int end = this.rangeEnd();
      final int count = Math.max(1, end - s + 1);
      final Alert confirm = mkAlert(Alert.AlertType.CONFIRMATION,
        String.format("Bake two-handed grip constraints across keys %d..%d (%d corrective keyframes)?", s, end, count),
        ButtonType.OK, ButtonType.CANCEL);
      confirm.setHeaderText("Bake Grip Constraints to Range");
      confirm.showAndWait().ifPresent(r -> {
        if(r == ButtonType.OK) {
          this.bakeGripConstraints(s, end, 1.0f);
        }
      });
    });
    this.autoKeyBox.setSelected(autoKeyPreference());
    this.autoKeyBox.setTooltip(tip("On: every pose change you make while paused is saved as a correction at this frame (Undo reverses it). Playing, scrubbing, preview, blending and camera changes record nothing.\nOff: press K to keep a change."));
    this.autoKeyBox.textProperty().bind(javafx.beans.binding.Bindings.when(this.autoKeyBox.selectedProperty()).then("Auto Key ● recording").otherwise("Auto Key off"));
    this.autoKeyBox.setAccessibleText("Auto Key: record pose changes as corrections automatically");
    this.autoKeyBox.setOnAction(e -> {
      this.autoKeyBox.setStyle(autoKeyStyle(this.autoKeyBox.isSelected()));
      saveAutoKeyPreference(this.autoKeyBox.isSelected());
      this.say(this.autoKeyBox.isSelected() ? "Auto Key on: pose changes are recorded as corrections." : "Auto Key off: press K to keep a pose change.");
    });

    this.scopeBox.getItems().setAll(StudioCorrectionLayer.Scope.values());
    this.scopeBox.setValue(StudioCorrectionLayer.Scope.SELECTED_JOINTS);
    this.scopeBox.setTooltip(tip("Which joints or weapon channels are captured in corrective keyframes"));
    this.regionBox.getItems().setAll(BodyRegion.values());
    this.regionBox.setValue(BodyRegion.LEFT_ARM);
    this.regionBox.setTooltip(tip("Body region used when Scope is 'Selected body region'"));
    this.scopeBox.valueProperty().addListener((o, a, b) -> this.updateScopeEffect());
    this.regionBox.valueProperty().addListener((o, a, b) -> this.updateScopeEffect());

    this.btnModeNative.setToggleGroup(this.previewGroup);
    this.btnModeCorrected.setToggleGroup(this.previewGroup);
    this.btnModeBlended.setToggleGroup(this.previewGroup);
    this.btnModeBlended.setSelected(true);
    this.btnModeNative.setOnAction(e -> { this.previewMode = PreviewMode.NATIVE; this.applyPlayheadPose(); });
    this.btnModeCorrected.setOnAction(e -> { this.previewMode = PreviewMode.CORRECTED; this.applyPlayheadPose(); });
    this.btnModeBlended.setOnAction(e -> { this.previewMode = PreviewMode.BLENDED; this.applyPlayheadPose(); });
    this.btnModeNative.setText("Baseline only");
    this.btnModeNative.setTooltip(tip("Show the loaded baseline pose (Native or Production) with your corrective keys hidden. This is NOT the Native/Production baseline selector (Battle tab)"));
    this.btnModeCorrected.setTooltip(tip("Show the baseline with corrective keys applied at full strength"));
    this.btnModeBlended.setTooltip(tip("Show the baseline with corrective keys applied through the blend range and strength"));
    this.nativeGhostBox.setText("Baseline Ghost");
    this.nativeGhostBox.setTooltip(tip("Show semi-transparent skeleton overlay of the loaded baseline pose (Native or Production), without your corrections"));
    this.nativeGhostBox.setOnAction(e -> this.updateOverlay());

    final javafx.scene.control.MenuButton keysMenu = this.buildKeysMenuButton();
    final Label scopeLabel = new Label("Scope:");
    // Preview choice and correction authoring share one row; both stay visible without scrolling.
    for(final ToggleButton choice : new ToggleButton[] {this.btnModeNative, this.btnModeCorrected, this.btnModeBlended}) {
      choice.getStyleClass().add("preview-choice");
    }
    final Label previewLabel = timelineLabel("Preview", this.btnModeNative);
    previewLabel.setTooltip(tip("Only changes what you look at here. It never changes your corrections or what is exported."));
    final HBox previewGroupBox = new HBox(2, previewLabel, this.btnModeNative, this.btnModeCorrected, this.btnModeBlended);
    previewGroupBox.setAlignment(Pos.CENTER_LEFT);
    HBox.setMargin(previewLabel, new Insets(0, 4, 0, 0));
    final HBox scopeGroup = new HBox(4, scopeLabel, this.scopeBox, this.regionBox);
    scopeGroup.setAlignment(Pos.CENTER_LEFT);
    this.tag(keysMenu, ExperienceMode.INTERMEDIATE, "timeline.keysMenu");
    this.tag(this.selectionLabel, ExperienceMode.INTERMEDIATE, "timeline.selection");
    this.tag(this.autoKeyBox, ExperienceMode.BEGINNER, "timeline.autoKey");   // on by default, so every level can see and turn it off
    this.tag(scopeLabel, ExperienceMode.INTERMEDIATE, "timeline.scopeLabel");
    this.tag(this.scopeBox, ExperienceMode.INTERMEDIATE, "timeline.scope");
    this.tag(this.regionBox, ExperienceMode.INTERMEDIATE, "timeline.region");
    this.tag(this.nativeGhostBox, ExperienceMode.INTERMEDIATE, "timeline.ghost");

    // M3 blending row
    this.blendRangeBox.setSelected(false);
    this.blendRangeBox.setTooltip(tip("Apply these fade ranges in the blended preview and in supported runtime exports. With the range off, strength applies across the clip."));
    this.blendRangeBox.setOnAction(e -> {
      if(this.syncingBlendControls) return;
      this.forceUndoPoint();
      this.correctionLayer.blendRangeEnabled = this.blendRangeBox.isSelected();
      this.applyPlayheadPose();
    });
    this.wireFadeSpinner(this.blendInStartSpin, v -> this.correctionLayer.blendInStart = v,
      "Key where the animation starts transitioning smoothly from the original pose into your corrections.");
    this.wireFadeSpinner(this.blendInEndSpin, v -> this.correctionLayer.blendInEnd = v,
      "Key where your corrections reach full strength.");
    this.wireFadeSpinner(this.blendOutStartSpin, v -> this.correctionLayer.blendOutStart = v,
      "Key where your corrections start transitioning smoothly back to the original pose.");
    this.wireFadeSpinner(this.blendOutEndSpin, v -> this.correctionLayer.blendOutEnd = v,
      "Key where the animation returns completely to the original pose.");
    this.strengthSlider.setPrefWidth(95);
    this.strengthSlider.valueProperty().addListener((o, a, b) -> {
      this.strengthLabel.setText(Math.round(b.doubleValue()) + "%");
      this.editBlendValue(b, v -> this.correctionLayer.strength = v / 100f);
    });
    this.easingBox.setTooltip(tip("How your correction fades in and out at the Blend In / Blend Out ranges: Linear is a steady ramp, Smoothstep eases in and out. It does not change how the animation moves between two of your keys."));
    this.holdPoseBox.setTooltip(tip("Hold each of your keys until the next one, then jump (no gradual change between your keys). Off = the pose changes smoothly from one key to the next."));
    this.strengthSlider.setTooltip(tip("Scales the correction in the blended preview and in supported runtime exports. At 0% only the baseline remains."));
    this.easingBox.getItems().setAll(StudioCorrectionLayer.Easing.values());
    this.easingBox.setValue(StudioCorrectionLayer.Easing.SMOOTHSTEP);
    this.easingBox.setOnAction(e -> {
      if(!this.syncingBlendControls && this.easingBox.getValue() != null) {
        this.forceUndoPoint();
        this.correctionLayer.easing = this.easingBox.getValue();
        this.applyPlayheadPose();
      }
    });
    this.holdPoseBox.setOnAction(e -> {
      if(this.syncingBlendControls) return;
      this.forceUndoPoint();
      this.correctionLayer.holdPose = this.holdPoseBox.isSelected();
      this.applyPlayheadPose();
    });

    this.blendRangeBox.setText("Apply fade to corrected keys");
    this.blendRangeBox.setTooltip(tip("Smoothly fade your corrected keys in and out using the fade range, strength and easing. These settings are saved into exported game corrections."));
    final FlowPane correctionControls = new FlowPane(6, 4, this.blendRangeBox,
      timelineLabel("Strength", this.strengthSlider), this.strengthSlider, this.strengthLabel,
      timelineLabel("Easing", this.easingBox), this.easingBox,
      new HBox(4, timelineLabel("Fade-in start", this.blendInStartSpin), this.blendInStartSpin),
      new HBox(4, timelineLabel("Fade-in end", this.blendInEndSpin), this.blendInEndSpin),
      new HBox(4, timelineLabel("Fade-out start", this.blendOutStartSpin), this.blendOutStartSpin),
      new HBox(4, timelineLabel("Fade-out end", this.blendOutEndSpin), this.blendOutEndSpin));
    correctionControls.setAlignment(Pos.CENTER_LEFT);
    // The blending settings fold away; the level rule is on the wrapper and the user's open/closed choice on the row inside it.
    final Label blendHint = new Label("These settings do not show while Preview is not Blended. They are still saved in exported corrections.");
    blendHint.setWrapText(true);
    blendHint.setStyle("-fx-text-fill: #ffd166; -fx-font-size: 11px;");
    blendHint.setMinHeight(javafx.scene.layout.Region.USE_PREF_SIZE);
    blendHint.managedProperty().bind(this.btnModeBlended.selectedProperty().not());
    blendHint.visibleProperty().bind(blendHint.managedProperty());
    final VBox blendPanel = new VBox(2, blendHint, correctionControls);
    blendPanel.managedProperty().bind(this.btnTimelineBlend.selectedProperty());
    blendPanel.visibleProperty().bind(blendPanel.managedProperty());
    final VBox blendSection = new VBox(blendPanel);
    this.btnTimelineBlend.textProperty().bind(javafx.beans.binding.Bindings.when(this.btnTimelineBlend.selectedProperty())
      .then("▾ Blending").otherwise("▸ Blending"));
    this.btnTimelineBlend.setAccessibleText("Blending settings");
    this.btnTimelineBlend.setTooltip(tip("Show or hide strength, easing and the fade-in / fade-out range of your corrections."));
    this.btnTimelineBlend.setOnAction(e -> this.windowLayout.fitTimeline());
    this.tag(blendSection, ExperienceMode.INTERMEDIATE, "timeline.blendRow");
    this.tag(this.btnTimelineBlend, ExperienceMode.INTERMEDIATE, "timeline.blendToggle");

    this.buildTrackTree();
    this.trackTree.setPrefWidth(190);
    this.trackTree.setMinWidth(140);
    this.trackTree.setPrefHeight(96);
    this.trackTree.setShowRoot(false);
    this.trackTree.setStyle("-fx-control-inner-background: #181b20; -fx-text-fill: #d0d7de;");
    this.trackTree.expandedItemCountProperty().addListener((o, a, b) -> this.timelineTrack.redraw());

    this.timelineTrack.install();

    final HBox tracksArea = new HBox(4, this.trackTree, this.timelineTrack.content());
    HBox.setHgrow(this.timelineTrack.content(), Priority.ALWAYS);
    VBox.setVgrow(tracksArea, Priority.ALWAYS);

    final HBox playbackGroup = new HBox(4, this.btnPlay, this.btnFirst, this.btnPrevKey, this.btnPrevFrame, this.btnNextFrame, this.btnNextKey, this.btnLast, this.loopBox);
    playbackGroup.setAlignment(Pos.CENTER_LEFT);
    for(final ButtonBase b : new ButtonBase[] {this.btnFirst, this.btnPrevKey, this.btnPrevFrame, this.btnNextFrame, this.btnNextKey, this.btnLast}) {
      b.setAccessibleText(b.getTooltip().getText());
    }
    final FlowPane provRow = new FlowPane(6, 4, playbackGroup, timelineSeparator(), fileGroup, timelineSeparator(), this.timeLabel);
    provRow.setAlignment(Pos.CENTER_LEFT);
    final Label optionSeparator = timelineSeparator();
    this.tag(optionSeparator, ExperienceMode.INTERMEDIATE, "timeline.optionSeparator");
    // Beginner view hides the Blending settings, so it gets one strength control for what "Blended" shows. It is the same saved value.
    final Slider simpleStrength = new Slider(0, 100, this.strengthSlider.getValue());
    simpleStrength.setPrefWidth(95);
    simpleStrength.valueProperty().bindBidirectional(this.strengthSlider.valueProperty());
    simpleStrength.setAccessibleText("How strong your changes are when Blended is shown");
    simpleStrength.setTooltip(tip("How strong your changes are in the Blended preview and in the game: 100% is your full change, 0% is the original animation."));
    simpleStrength.valueProperty().addListener((o, a, b) -> {
      if(!this.syncingBlendControls && (simpleStrength.isValueChanging() || simpleStrength.isPressed() || simpleStrength.isFocused()) && !this.btnModeBlended.isSelected()) {
        this.btnModeBlended.fire();
      }
    });
    final Label simpleValue = new Label();
    simpleValue.textProperty().bind(this.strengthLabel.textProperty());
    simpleValue.setStyle("-fx-text-fill: #c8d1dc;");
    final Label simpleName = timelineLabel("Change strength", simpleStrength);
    simpleName.setStyle("-fx-text-fill: #c8d1dc;");
    final HBox simpleBlend = new HBox(4, simpleName, simpleStrength, simpleValue);
    simpleBlend.setAlignment(Pos.CENTER_LEFT);
    this.rule("timeline.simpleBlend", simpleBlend, () -> this.mode == ExperienceMode.BEGINNER);
    final FlowPane authorRow = new FlowPane(6, 4,
      previewGroupBox, simpleBlend, this.nativeGhostBox, timelineSeparator(),
      this.btnInsertKey, this.btnDeleteKey, this.btnResetFrame, this.btnBakeGrips, keysMenu, this.selectionLabel, this.autoKeyBox, scopeGroup, optionSeparator,
      this.btnTimelineBlend, this.btnTimelineMore);
    authorRow.setAlignment(Pos.CENTER_LEFT);
    this.loopBox.setStyle("-fx-text-fill: #c8d1dc;");
    this.nativeGhostBox.setStyle("-fx-text-fill: #c8d1dc;");
    this.autoKeyBox.setStyle(autoKeyStyle(this.autoKeyBox.isSelected()));
    scopeLabel.setStyle("-fx-text-fill: #c8d1dc;");
    for(final FlowPane row : new FlowPane[] {moreRow, correctionControls}) {
      for(final var node : row.getChildren()) {
        if(node instanceof Label l) {
          l.setStyle("-fx-text-fill: #c8d1dc;");
        } else if(node instanceof CheckBox cb) {
          cb.setStyle("-fx-text-fill: #c8d1dc;");
        }
      }
    }

    this.guideLabel.setWrapText(true);
    this.guideLabel.setMaxWidth(900);
    this.guideLabel.setStyle("-fx-text-fill: #cfe8ff; -fx-font-size: 12px;");
    this.scopeEffectLabel.setWrapText(true);
    this.scopeEffectLabel.setMaxWidth(Double.MAX_VALUE);
    this.scopeEffectLabel.setMinHeight(javafx.scene.layout.Region.USE_PREF_SIZE);
    this.scopeEffectLabel.setStyle("-fx-text-fill: #e879f9; -fx-font-size: 12px;");
    this.scopeEffectLabel.setTooltip(tip("What a key you save right now will change. It follows the Scope. Nothing outside this is touched."));
    this.guideLabel.setManaged(false);
    this.guideLabel.setVisible(false);
    this.tag(this.trackTree, ExperienceMode.INTERMEDIATE, "timeline.tracks");
    this.tag(this.provenanceLabel, ExperienceMode.ADVANCED, "timeline.provenance");
    this.tag(this.btnBakeGrips, ExperienceMode.INTERMEDIATE, "timeline.bake");
    final VBox timelineBody = new VBox(4, blendSection, moreRow, this.scopeEffectLabel, tracksArea, this.provenanceLabel);
    final ScrollPane timelineBodyScroll = new ScrollPane(timelineBody);
    timelineBodyScroll.setFitToWidth(true);
    timelineBodyScroll.setFitToHeight(true);
    timelineBodyScroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
    timelineBodyScroll.setStyle("-fx-background: #1f2329; -fx-background-color: #1f2329;");
    VBox.setVgrow(timelineBodyScroll, Priority.ALWAYS);

    final VBox timelinePrimary = new VBox(4, provRow, authorRow, this.draftBar, this.noticeLabel);
    timelinePrimary.setMinHeight(javafx.scene.layout.Region.USE_PREF_SIZE);
    final VBox box = new VBox(4, timelinePrimary, timelineBodyScroll);
    box.setPadding(new Insets(6, 10, 6, 10));
    box.setMinHeight(36);
    box.setStyle("-fx-background-color: #1f2329; -fx-border-color: #363c46; -fx-border-width: 1 0 0 0;");
    return new StudioWindowLayout.Timeline(box, timelinePrimary, timelineBody, timelineBodyScroll);
  }

  private static Label timelineSeparator() {
    final Label separator = new Label("│");
    separator.getStyleClass().add("timeline-separator");
    return separator;
  }

  private static Label timelineLabel(final String text, final javafx.scene.Node control) {
    final Label label = new Label(text);
    label.setLabelFor(control);
    label.setStyle("-fx-text-fill: #c8d1dc;");
    return label;
  }

  private void wireFadeSpinner(final Spinner<Double> sp, final java.util.function.Consumer<Float> setter, final String tooltipText) {
    sp.setPrefWidth(62);
    sp.setEditable(true);
    sp.setTooltip(tip(tooltipText));
    sp.valueProperty().addListener((o, a, b) -> {
      sp.getEditor().setStyle("");
      this.editBlendValue(b, setter);
    });
    sp.getEditor().textProperty().addListener((o, oldText, newText) -> {
      if(this.syncingBlendControls) {
        return;
      }
      final String trimmed = newText == null ? "" : newText.trim();
      final Double parsed = parseFadeDouble(trimmed);
      if(parsed != null) {
        sp.getEditor().setStyle("");
        if(sp.getValue() == null || Math.abs(sp.getValue() - parsed) > 1e-6) {
          sp.getValueFactory().setValue(parsed);
        }
      } else {
        sp.getEditor().setStyle("-fx-border-color: #d97706; -fx-border-width: 1.5; -fx-border-radius: 2;");
      }
    });
    sp.focusedProperty().addListener((o, was, isNow) -> {
      if(!isNow) {
        this.commitFadeSpinner(sp);
      }
    });
    sp.getEditor().setOnAction(e -> this.commitFadeSpinner(sp));
  }

  private static Double parseFadeDouble(final String text) {
    if(text == null || text.isEmpty()) {
      return null;
    }
    try {
      final double v = Double.parseDouble(text);
      return Double.isFinite(v) && v >= 0.0 && v <= 1000.0 ? v : null;
    } catch(final NumberFormatException ignored) {
      return null;
    }
  }

  private void commitFadeSpinner(final Spinner<Double> sp) {
    final Double parsed = parseFadeDouble(sp.getEditor().getText() == null ? "" : sp.getEditor().getText().trim());
    if(parsed != null) {
      sp.getEditor().setStyle("");
      if(sp.getValue() == null || Math.abs(sp.getValue() - parsed) > 1e-6) {
        sp.getValueFactory().setValue(parsed);
      }
    } else if(sp.getValue() != null) {
      // Revert invalid/incomplete text to the last valid value without mutating the underlying fade setting.
      this.syncingBlendControls = true;
      try {
        sp.getEditor().setText(sp.getValueFactory().getConverter().toString(sp.getValue()));
        sp.getEditor().setStyle("");
      } finally {
        this.syncingBlendControls = false;
      }
    }
  }

  void commitPendingFadeEdits() {
    this.commitFadeSpinner(this.blendInStartSpin);
    this.commitFadeSpinner(this.blendInEndSpin);
    this.commitFadeSpinner(this.blendOutStartSpin);
    this.commitFadeSpinner(this.blendOutEndSpin);
  }

  Spinner<Double> fadeSpinnerForTest(final int index) {
    return switch(index) {
      case 0 -> this.blendInStartSpin;
      case 1 -> this.blendInEndSpin;
      case 2 -> this.blendOutStartSpin;
      default -> this.blendOutEndSpin;
    };
  }

  private void editBlendValue(final Number value, final java.util.function.Consumer<Float> set) {
    if(value != null && !this.syncingBlendControls) {
      this.recordUndo();
      set.accept(value.floatValue());
      this.applyPlayheadPose();
    }
  }

  private void refreshBlendControls() {
    this.syncingBlendControls = true;
    try {
      this.blendRangeBox.setSelected(this.correctionLayer.blendRangeEnabled);
      this.blendInStartSpin.getValueFactory().setValue((double)this.correctionLayer.blendInStart);
      this.blendInEndSpin.getValueFactory().setValue((double)this.correctionLayer.blendInEnd);
      this.blendOutStartSpin.getValueFactory().setValue((double)this.correctionLayer.blendOutStart);
      this.blendOutEndSpin.getValueFactory().setValue((double)this.correctionLayer.blendOutEnd);
      this.strengthSlider.setValue(this.correctionLayer.strength * 100.0);
      this.easingBox.setValue(this.correctionLayer.easing);
      this.holdPoseBox.setSelected(this.correctionLayer.holdPose);
    } finally {
      this.syncingBlendControls = false;
    }
  }

  private void addInspectorTab(final InspectorTab feature, final String title, final VBox content) {
    if(feature == InspectorTab.DIAGNOSTICS) {
      this.registerInspectorTab(feature, title, content);
      return;
    }
    wrapLabels(content);
    final ScrollPane sp = new ScrollPane(content);
    sp.setFitToWidth(true);
    sp.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
    sp.setVbarPolicy(ScrollPane.ScrollBarPolicy.AS_NEEDED);
    sp.setStyle("-fx-background-color: transparent;");
    this.registerInspectorTab(feature, title, sp);
  }

  private void registerInspectorTab(final InspectorTab feature, final String title, final javafx.scene.Node content) {
    final Tab tab = new Tab(title, content);
    tab.setUserData(feature);
    tab.setId("inspector-" + feature.name().toLowerCase(java.util.Locale.ROOT).replace('_', '-'));
    this.inspectorTabList.put(feature, tab);
  }

  private MenuBar buildMenuBar() {
    final Menu fileMenu = new Menu("File");
    final MenuItem mLoadAnim = new MenuItem("Load Animation...");
    mLoadAnim.setOnAction(e -> this.chooseAndLoadClip());
    final MenuItem mLoadProj = new MenuItem("Open Project...");
    mLoadProj.setOnAction(e -> this.projectDialogs.chooseAndLoadProject());
    final MenuItem mImportCorr = new MenuItem("Import Game Correction...");
    mImportCorr.setOnAction(e -> this.projectDialogs.chooseCorrectionImport());
    final MenuItem mRecoverPrevious = new MenuItem("Recover Previous Project...");
    mRecoverPrevious.setOnAction(e -> this.projectDialogs.choosePreviousProject());
    final MenuItem mRecover = new MenuItem("Recover Interrupted Session...");
    mRecover.setOnAction(e -> this.projectDialogs.chooseRecovery());
    final MenuItem mSavePose = new MenuItem("Save Pose (single pose file)");
    mSavePose.setOnAction(e -> { if(this.clip != null) this.writeClipFile(this.animSavedFile, true); else this.writeFile(this.savedFile, true); });
    this.menuSave.setOnAction(e -> this.saveProject());
    this.menuSaveAs.setOnAction(e -> this.saveProjectAs());
    final MenuItem mExportPose = new MenuItem("Export Pose Copy (not the game file)");
    mExportPose.setOnAction(e -> this.export());
    final MenuItem mExportCorr = new MenuItem("Export for the Game...");
    mExportCorr.setOnAction(e -> this.projectDialogs.exportCorrectionFile());
    final MenuItem mCorrectionFolder = new MenuItem("Set Game Corrections Folder...");
    mCorrectionFolder.setOnAction(e -> this.liveGame.chooseGameCorrectionsFolder());
    final MenuItem mImportWeapon = new MenuItem("Import Custom Weapon...");
    mImportWeapon.setOnAction(e -> WeaponImportUi.showImportDialog(this));
    final MenuItem mOpenImported = new MenuItem("Open Imported Weapon...");
    mOpenImported.setOnAction(e -> WeaponImportUi.showOpenDialog(this));
    final MenuItem mImportCharacter = new MenuItem("Import Custom Character...");
    mImportCharacter.setOnAction(e -> CharacterImportUi.showImportDialog(this));
    final MenuItem mOpenCharacter = new MenuItem("Open Imported Character...");
    mOpenCharacter.setOnAction(e -> CharacterImportUi.showOpenDialog(this));
    final MenuItem mExplorer = new MenuItem("Scene Explorer...  (Ctrl+Shift+E)");
    mExplorer.setAccelerator(new javafx.scene.input.KeyCodeCombination(KeyCode.E, javafx.scene.input.KeyCombination.SHORTCUT_DOWN, javafx.scene.input.KeyCombination.SHIFT_DOWN));
    mExplorer.setOnAction(e -> PoseStudioApp.showSceneExplorer(this));
    final MenuItem mNativeActors = new MenuItem("Native Actor Inspection…");
    mNativeActors.setOnAction(e -> PoseStudioApp.showNativeActors(this));
    final MenuItem mReplacements = new MenuItem("Character Replacements...");
    mReplacements.setOnAction(e -> StudioReplacementsDialog.show(this));
    fileMenu.getItems().addAll(mExplorer, mNativeActors, new SeparatorMenuItem(), mLoadAnim, mLoadProj, this.menuSave, this.menuSaveAs, mRecoverPrevious, mRecover,
      new SeparatorMenuItem(), mImportCorr, mExportCorr, mCorrectionFolder, new SeparatorMenuItem(), mSavePose, mExportPose, new SeparatorMenuItem(), mImportWeapon,
      mOpenImported, new SeparatorMenuItem(), mImportCharacter, mOpenCharacter, mReplacements);
    if(this.rig.imported) {
      final MenuItem mPackage = new MenuItem("Build or Activate Package...");
      mPackage.setOnAction(e -> this.showPackageTab());
      fileMenu.getItems().add(mPackage);
    }

    final Menu editMenu = new Menu("Edit");
    final MenuItem mUndo = new MenuItem("Undo (Ctrl+Z)");
    mUndo.setOnAction(e -> this.undo());
    final MenuItem mRedo = new MenuItem("Redo (Ctrl+Y)");
    mRedo.setOnAction(e -> this.redo());
    final MenuItem mResetJoint = new MenuItem("Reset Joint");
    mResetJoint.setOnAction(e -> this.resetSelected());
    final MenuItem mResetPose = new MenuItem("Reset Pose");
    mResetPose.setOnAction(e -> this.resetAll());
    editMenu.getItems().addAll(mUndo, mRedo, new SeparatorMenuItem(), mResetJoint, mResetPose);

    final Menu animMenu = new Menu("Animation");
    final MenuItem mPlay = new MenuItem("Play / Pause (Space)");
    mPlay.setOnAction(e -> { if(this.clip != null) this.setPlaying(!this.playing); });
    final MenuItem mInsert = new MenuItem("Insert / Update Key (K)");
    mInsert.setOnAction(e -> this.insertOrUpdateCorrectiveKey());
    final MenuItem mDelete = new MenuItem("Delete Key");
    mDelete.setOnAction(e -> this.deleteCorrectiveKey());
    final MenuItem mBake = new MenuItem("Save grip adjustments to keyframes...");
    mBake.setOnAction(e -> this.btnBakeGrips.fire());
    final MenuItem mResetFrame = new MenuItem("Clear Frame Key (back to loaded baseline)");
    mResetFrame.setOnAction(e -> this.resetFrameToNative());
    animMenu.getItems().addAll(mPlay, new SeparatorMenuItem(), mInsert, mDelete, mBake, new SeparatorMenuItem(), mResetFrame);

    final Menu viewMenu = new Menu("View");
    this.windowLayout.addPanelMenuItems(viewMenu);
    final Menu camMenu = new Menu("Camera Preset");
    final String[] camNames = {"Front", "Back", "Left", "Right", "Top"};
    final float[][] camAngles = {{0, 7}, {180, 7}, {90, 7}, {-90, 7}, {0, 85}};
    for(int i = 0; i < camNames.length; i++) {
      final float[] a = camAngles[i];
      final MenuItem ci = new MenuItem(camNames[i]);
      ci.setOnAction(e -> this.setView(a[0], a[1]));
      camMenu.getItems().add(ci);
    }
    final MenuItem mResetLayout = new MenuItem("Reset Layout");
    mResetLayout.setOnAction(e -> this.resetLayout());
    final MenuItem mMessages = new MenuItem("Recent Messages...");
    mMessages.setOnAction(e -> this.showRecentMessages());
    viewMenu.getItems().addAll(new SeparatorMenuItem(), camMenu, new SeparatorMenuItem(), mResetLayout, mMessages);
    if(this.rig.imported) {
      final MenuItem mDiagnostics = new MenuItem("Open Diagnostics");
      mDiagnostics.setOnAction(e -> {
        this.setRightCollapsed(false);
        this.selectInspectorTab(InspectorTab.DIAGNOSTICS);
      });
      viewMenu.getItems().add(mDiagnostics);
    }

    final Menu helpMenu = new Menu("Help");
    final MenuItem mShortcuts = new MenuItem("Keyboard Shortcuts & Usage");
    mShortcuts.setOnAction(e -> {
      final Alert a = mkAlert(Alert.AlertType.INFORMATION,
        "Orbit: Left-drag viewport  |  Pan: Right/Middle-drag  |  Zoom: Wheel\n"
          + "Play/Pause: Space  |  Insert/Update Key: K\n"
          + "Undo: Ctrl+Z  |  Redo: Ctrl+Y / Ctrl+Shift+Z  |  Save project: Ctrl+S  |  Save As: Ctrl+Shift+S\n"
          + "Timeline: click a key to select; Ctrl+click toggles; Shift+click selects a range; Ctrl+A all; Esc none\n"
          + "Keys: Ctrl+C copy | Ctrl+V paste at playhead | Ctrl+D duplicate | Delete remove | Alt+Left/Right move (Shift = whole key) | Ctrl+I import pose\n"
          + "Navigate: Left/Right frame | Ctrl+Left/Right previous/next key | Home/End range ends | + / - zoom | 0 or F fit/selection | Ctrl+wheel zoom\n"
          + "Use FK/IK mode in the top bar; drag SplitPane dividers to resize panels.",
        ButtonType.OK);
      a.setHeaderText("LOD Character Studio Controls");
      a.showAndWait();
    });
    helpMenu.getItems().addAll(this.editorHelp.helpMenuItems());
    helpMenu.getItems().add(new SeparatorMenuItem());
    helpMenu.getItems().add(mShortcuts);
    return new MenuBar(fileMenu, editMenu, animMenu, viewMenu, helpMenu);
  }

  public TabPane inspectorTabs() {
    return this.inspectorTabs;
  }

  public boolean isLeftCollapsed() {
    return this.windowLayout.isLeftCollapsed();
  }

  public boolean isRightCollapsed() {
    return this.windowLayout.isRightCollapsed();
  }

  public boolean isTimelineCollapsed() {
    return this.windowLayout.isTimelineCollapsed();
  }

  public void setLeftCollapsed(final boolean collapsed) {
    this.windowLayout.setLeftCollapsed(collapsed);
  }

  public void setRightCollapsed(final boolean collapsed) {
    this.windowLayout.setRightCollapsed(collapsed);
  }

  public void setTimelineCollapsed(final boolean collapsed, final boolean explicit) {
    this.windowLayout.setTimelineCollapsed(collapsed, explicit);
  }

  public void applyLayoutPrefs(final StudioLayoutPrefs prefs) {
    if(prefs == null) {
      return;
    }
    this.windowLayout.applyPrefs(this.root.getWidth(), prefs, this.btnTimelineBlend);
    if(this.rig.imported) {
      // Freshly mounted imported characters land on Imported Character unless the caller already had an imported-specific tab selected.
      InspectorTab desired = InspectorTab.IMPORTED;
      if(prefs.selectedTabId != null && !prefs.selectedTabId.isBlank()) {
        try {
          final InspectorTab parsed = InspectorTab.valueOf(prefs.selectedTabId);
          if(parsed == InspectorTab.IMPORTED || parsed == InspectorTab.DIAGNOSTICS || parsed == InspectorTab.PACKAGE) {
            desired = parsed;
          }
        } catch(final IllegalArgumentException ignored) { }
      }
      if(!this.selectInspectorTab(desired)) {
        this.selectInspectorTab(InspectorTab.IMPORTED);
      }
    } else if(prefs.selectedTabId != null && !prefs.selectedTabId.isBlank()) {
      boolean selectedSemantic = false;
      try {
        selectedSemantic = this.selectInspectorTab(InspectorTab.valueOf(prefs.selectedTabId));
      } catch(final IllegalArgumentException ignored) { }
      if(!selectedSemantic) {
        this.inspectorTabs.getSelectionModel().select(Math.max(0, Math.min(Math.max(0, this.inspectorTabs.getTabs().size() - 1), prefs.selectedTab)));
      }
    } else {
      this.inspectorTabs.getSelectionModel().select(Math.max(0, Math.min(3, prefs.selectedTab)));
    }
  }

  public StudioLayoutPrefs captureLayoutPrefs() {
    final StudioLayoutPrefs p = this.windowLayout.capturePrefs();
    p.blendingExpanded = this.btnTimelineBlend.isSelected();
    p.selectedTab = Math.max(0, this.inspectorTabs.getSelectionModel().getSelectedIndex());
    p.selectedTabId = this.selectedInspectorTab().name();
    return p;
  }

  /** Opens the Package tab, bringing the inspector back first if it was hidden. */
  void showPackageTab() {
    this.setRightCollapsed(false);
    this.selectInspectorTab(InspectorTab.PACKAGE);
  }

  public void resetLayout() {
    final StudioLayoutPrefs def = StudioLayoutPrefs.defaults();
    def.timelineCollapsed = false;
    this.applyLayoutPrefs(def);
    this.say("Layout reset to defaults");
  }

  private void buildTrackTree() {
    final TreeItem<TrackNode> rootItem = new TreeItem<>(new TrackNode("Tracks", null, -1));
    for(final BodyRegion region : BodyRegion.values()) {
      final TreeItem<TrackNode> item = new TreeItem<>(new TrackNode(region.label, region, -1));
      if(region != BodyRegion.FULL_BODY && region != BodyRegion.WEAPON_POS && region != BodyRegion.WEAPON_ROT) {
        for(int j = 0; j < this.rig.jointCount; j++) {
          if(region.containsJoint(this.rig.names[j])) {
            item.getChildren().add(new TreeItem<>(new TrackNode("  " + this.rig.names[j], region, j)));
          }
        }
      }
      rootItem.getChildren().add(item);
    }
    this.trackTree.setRoot(rootItem);
  }

  private void rebuildTree() {
    final boolean fingers = this.showFingers.isSelected();
    final TreeItem<Integer>[] items = new TreeItem[this.rig.jointCount];
    TreeItem<Integer> rootItem = null;
    for(int j = 0; j < this.rig.jointCount; j++) {
      if(this.rig.names[j].equals("neutral_bone") || (!fingers && this.rig.isFinger(j))) {
        continue;
      }
      items[j] = new TreeItem<>(j);
      items[j].setExpanded(true);
    }
    for(int j = 0; j < this.rig.jointCount; j++) {
      if(items[j] == null) {
        continue;
      }
      if(this.rig.parents[j] < 0) {
        rootItem = items[j];
      } else if(items[this.rig.parents[j]] != null) {
        items[this.rig.parents[j]].getChildren().add(items[j]);
      }
    }
    this.tree.setRoot(rootItem);
    if(this.selected >= 0) {
      final TreeItem<Integer> item = this.findItem(rootItem, this.selected);
      if(item != null) {
        this.tree.getSelectionModel().select(item);
      }
    }
  }

  /** Moves the selected weapon or, for any other selection, the whole figure (root offset) along one axis, in centimetres. Package-visible as a test hook for the real authoring path. */
  void moveFromControls(final int axis, final float centimetres) {
    this.recordUndo();
    if(this.selected == WEAPON) {
      this.pose.weaponPos[axis] = centimetres / 100f;
      if(this.weaponConstraint.mode == StudioWeaponConstraint.Mode.TWO_HAND_WEAPON_DRIVEN) {
        this.solveWeaponConstraint();
      } else {
        this.captureActiveHandRelative();
      }
    } else {
      this.pose.rootOffset[axis] = centimetres / 100f;
    }
    this.markDirty();
    this.autosave.playFromStart();
  }

  /** Snaps the weapon grip (or origin when no grip offset is declared) to the given posed hand joint/palm point (in source metres). */
  public void snapWeaponToHand(final String jointName, final float[] localPoint) {
    if(this.weapon == null) {
      return;
    }
    this.flush();
    final Vector3f targetPos = StudioWeapon.handWorldTarget(this.rig, this.rot, this.pos, jointName, localPoint);
    if(targetPos == null) {
      this.say("Hand joint not found: " + jointName);
      return;
    }
    this.forceUndoPoint();
    final Vector3f origin = this.weapon.snapOriginForTarget(targetPos, this.pose.weaponEuler);
    this.pose.weaponPos = new float[] {origin.x, origin.y, origin.z};
    this.captureActiveHandRelative();
    this.select(WEAPON);
    this.afterBulkChange("Weapon snapped to " + jointName);
  }

  /** Aligns the weapon shaft (the prop's declared shaft axis, +X by default) from the lower hand (handJoint2) to the upper hand (handJoint) and snaps to the upper hand. */
  public void aimWeaponTwoHand() {
    if(this.weapon == null) {
      return;
    }
    this.flush();
    final Vector3f pUpper = StudioWeapon.handWorldTarget(this.rig, this.rot, this.pos, this.weapon.handJoint, this.weapon.handPoint);
    final Vector3f pLower = StudioWeapon.handWorldTarget(this.rig, this.rot, this.pos, this.weapon.handJoint2, this.weapon.handPoint2);
    if(pUpper == null || pLower == null) {
      this.snapWeaponToHand(this.weapon.handJoint, this.weapon.handPoint);
      return;
    }
    this.forceUndoPoint();
    this.pose.weaponEuler = StudioWeapon.eulerForShaftDir(new Vector3f(pUpper).sub(pLower), this.weapon.shaftAxisSource);
    final Vector3f origin = this.weapon.snapOriginForTarget(pUpper, this.pose.weaponEuler);
    this.pose.weaponPos = new float[] {origin.x, origin.y, origin.z};
    this.captureActiveHandRelative();
    this.select(WEAPON);
    this.afterBulkChange("Weapon aimed " + this.weapon.handJoint2 + " -> " + this.weapon.handJoint);
  }

  /** Sets the pelvis offset in metres (test hook and scripting). */
  public void setRootOffset(final float x, final float y, final float z) {
    this.recordUndo();
    this.pose.rootOffset = new float[] {x, y, z};
    this.afterBulkChange("Pelvis moved");
  }

  private void fromControls(final int axis) {
    if(this.selected == WEAPON) {
      this.recordUndo();
      this.pose.weaponEuler[axis] = (float)this.sliders[axis].getValue();
      this.captureActiveHandRelative();
      this.markDirty();
      if(this.ikMode && this.activeIkLimb != null) {
        this.initIkLimbFromPose(this.activeIkLimb);
      }
      this.autosave.playFromStart();
      return;
    }
    if(this.selected < 0) {
      return;
    }
    final float[] e = this.pose.euler[this.selected].clone();
    e[axis] = (float)this.sliders[axis].getValue();
    this.recordUndo();
    this.applyEuler(this.selected, e);
  }

  private void refreshControls() {
    this.suppress = true;
    try {
      final boolean isWeapon = this.selected == WEAPON && this.weapon != null;
      this.moveSectionLabel.setText(isWeapon ? "Weapon position (cm)" : this.w("Pelvis position (cm)", "Character position (cm)"));
      final StudioPose shown = this.drawnPose();   // so a held draft's numbers can be read and typed back
      final float[] activePos = isWeapon ? shown.weaponPos : shown.rootOffset;
      for(int k = 0; k < 3; k++) {
        final double cm = Math.round(activePos[k] * 1000) / 10.0;
        this.moveSliders[k].setValue(cm);
        this.moveSpinners[k].getValueFactory().setValue(cm);
      }
      this.groundBox.setSelected(shown.ground);
      this.moveSliders[1].setDisable(!isWeapon && shown.ground);
      this.moveSpinners[1].setDisable(!isWeapon && shown.ground);
      if(isWeapon) {
        this.jointLabel.setText("Weapon: " + this.weapon.name);
        for(int k = 0; k < 3; k++) {
          this.sliders[k].setMin(-180);
          this.sliders[k].setMax(180);
          final SpinnerValueFactory.DoubleSpinnerValueFactory f = (SpinnerValueFactory.DoubleSpinnerValueFactory)this.spinners[k].getValueFactory();
          f.setMin(-180);
          f.setMax(180);
          this.sliders[k].setValue(shown.weaponEuler[k]);
          f.setValue(Math.round(shown.weaponEuler[k] * 10) / 10.0);
        }
        return;
      }
      if(this.selected < 0) {
        this.jointLabel.setText("No joint selected");
        return;
      }
      final float[] e = shown.euler[this.selected];
      final String mirrorName = this.rig.mirrorOf[this.selected] >= 0 && this.rig.mirrorOf[this.selected] != this.selected ? "   (mirror: " + this.rig.names[this.rig.mirrorOf[this.selected]] + ")" : "";
      this.jointLabel.setText(this.rig.names[this.selected] + mirrorName);
      for(int k = 0; k < 3; k++) {
        final double lo = this.limits.isSelected() ? this.rig.limitLow(this.selected, k) : -180;
        final double hi = this.limits.isSelected() ? this.rig.limitHigh(this.selected, k) : 180;
        this.sliders[k].setMin(lo);
        this.sliders[k].setMax(hi);
        final SpinnerValueFactory.DoubleSpinnerValueFactory f = (SpinnerValueFactory.DoubleSpinnerValueFactory)this.spinners[k].getValueFactory();
        f.setMin(lo);
        f.setMax(hi);
        this.sliders[k].setValue(e[k]);
        f.setValue(Math.round(e[k] * 10) / 10.0);
      }
      this.updateIkControls();
      this.refreshWeaponConstraintControls();
    } finally {
      this.suppress = false;
    }
    this.tree.refresh();
  }

  private void refreshWeaponConstraintControls() {
    if(this.weapon == null) {
      return;
    }
    final boolean prev = this.suppress;
    this.suppress = true;
    try {
      this.weaponConstraintModeBox.setValue(this.weaponConstraint.mode);
      this.primaryHandBox.setValue(this.weaponConstraint.primary.limb);
      this.secondaryHandBox.setValue(this.weaponConstraint.secondary.limb);
      this.lockPrimaryBox.setSelected(this.weaponConstraint.primary.locked);
      this.lockSecondaryBox.setSelected(this.weaponConstraint.secondary.locked);
      this.orientPrimaryBox.setSelected(this.weaponConstraint.primary.maintainOrientation);
      this.orientSecondaryBox.setSelected(this.weaponConstraint.secondary.maintainOrientation);
      this.primaryErrLabel.setText(formatGripErr(this.weaponConstraint.primary));
      this.secondaryErrLabel.setText(formatGripErr(this.weaponConstraint.secondary));
    } finally {
      this.suppress = prev;
    }
  }

  private static String formatGripErr(final StudioWeaponConstraint.Grip g) {
    return g.statusText();
  }

  private void updateIkControls() {
    this.refreshContactUi();
    if(!this.ikMode) {
      this.ikReachLabel.setText("");
      return;
    }
    final boolean prevSuppress = this.suppress;
    this.suppress = true;
    try {
      if(this.activeIkLimb != null) {
        this.ikLimbBox.setValue(this.activeIkLimb);
        this.ikTargetSpinners[0].getValueFactory().setValue(Math.round(this.ikTargetWorld.x * 1000) / 10.0);
        this.ikTargetSpinners[1].getValueFactory().setValue(Math.round(this.ikTargetWorld.y * 1000) / 10.0);
        this.ikTargetSpinners[2].getValueFactory().setValue(Math.round(this.ikTargetWorld.z * 1000) / 10.0);
        this.ikPoleSlider.setValue(this.ikPoleRollDeg);
        final StudioIK.Chain c = this.ik.chain(this.activeIkLimb);
        if(c != null) {
          final String jointsNote = this.ikMaintainOrientBox.isSelected()
            ? c.limb.upperName + ", " + c.limb.midName + ", " + c.limb.endName
            : c.limb.upperName + ", " + c.limb.midName;
          this.ikInfoLabel.setText("Chain: " + c.limb.upperName + " -> " + c.limb.midName + " -> " + c.limb.endName + "  |  Key joints: " + jointsNote);
          final float errCm = this.ikResult.reachErrorM * 100f;
          if(!this.ikResult.solved || this.ikResult.reachable) {
            this.ikReachLabel.setText(String.format("Status: Reachable (err %.2f cm)", errCm));
            this.ikReachLabel.setStyle("-fx-text-fill: #1b7a36; -fx-font-weight: bold;");
          } else {
            this.ikReachLabel.setText(String.format("Status: Unreachable — clamped (err %.2f cm)", errCm));
            this.ikReachLabel.setStyle("-fx-text-fill: #c45d00; -fx-font-weight: bold;");
          }
        }
      }
    } finally {
      this.suppress = prevSuppress;
    }
  }

  // ---- files

  private void tryLoadSaved(final Path animFile) {
    this.savedPoseRevision = this.poseFileRevision(this.savedFile);
    this.workingPoseRevision = this.poseFileRevision(this.workingFile);
    this.savedClipRevision = this.poseFileRevision(this.animSavedFile);
    if(animFile != null && Files.exists(animFile)) {
      try {
        this.installClipFile(animFile, readClip(this.rig, this.weapon, animFile));
        return;
      } catch(final Exception e) {
        this.say("Could not load animation " + animFile.getFileName() + ": " + e.getMessage());
      }
    }
    for(final Path p : new Path[] {this.workingFile, this.savedFile}) {
      if(Files.exists(p)) {
        try {
          this.pose.set(StudioPose.parse(this.rig, Files.readString(p)));
          this.say("Loaded " + p.getFileName());
          return;
        } catch(final Exception e) {
          this.say("Could not load " + p.getFileName() + ": " + e.getMessage());
        }
      }
    }
    for(final Path p : new Path[] {this.animWorkingFile, this.animSavedFile}) {
      if(Files.exists(p)) {
        try {
          this.installClipFile(p, readClip(this.rig, this.weapon, p));
          return;
        } catch(final Exception e) {
          this.say("Could not load " + p.getFileName() + ": " + e.getMessage());
        }
      }
    }
  }

  private String poseFileRevision(final Path file) {
    try {
      return AuthoringFile.read(file).revision();
    } catch(final IOException e) {
      this.say("Cannot read " + file.getFileName() + ": " + e.getMessage());
      return "";
    }
  }

  /** Number of undo steps (test and inspection hook). */
  int undoDepth() {
    return this.undo.size();
  }

  public StudioClip clip() {
    return this.clip;
  }

  public float playheadKeyPos() {
    return this.playheadKeyPos;
  }

  public boolean isPlaying() {
    return this.playing;
  }

  public void setPlaying(final boolean playing) {
    if(playing) {
      this.commitPendingFadeEdits();
    }
    this.playing = playing && this.clip != null && this.clip.keyframeCount() > 1;
    if(this.playing && this.playheadKeyPos >= this.rangeEnd()) {
      this.setPlayheadKeyPos(this.rangeStart());
    }
    this.lastPlaybackNanos = 0;
    this.updateTimelineUi();
  }

  public void stepKeyframe(final int delta) {
    if(this.clip == null) {
      return;
    }
    final int current = delta < 0 ? (int)Math.ceil(this.playheadKeyPos - 1e-3f) : (int)Math.floor(this.playheadKeyPos + 1e-3f);
    final int next = Math.max(0, Math.min(this.clip.keyframeCount() - 1, current + delta));
    this.setPlayheadKeyPos(next);
  }

  /** Steps by {@code deltaTicks} native playback ticks (2 native ticks per native keyframe). */
  public void stepFrame(final int deltaTicks) {
    if(this.clip == null) {
      return;
    }
    final int currentTick = Math.round(this.playheadKeyPos * 2f);
    final int maxTick = (this.clip.keyframeCount() - 1) * 2;
    final int nextTick = Math.max(0, Math.min(maxTick, currentTick + deltaTicks));
    this.setPlayheadKeyPos(nextTick * 0.5f);
  }

  int rangeStart() {
    if(this.clip == null) {
      return 0;
    }
    final Integer v = this.rangeStartSpin.getValue();
    return v == null ? 0 : Math.max(0, Math.min(this.clip.keyframeCount() - 1, v));
  }

  int rangeEnd() {
    if(this.clip == null) {
      return 0;
    }
    final Integer v = this.rangeEndSpin.getValue();
    return v == null ? this.clip.keyframeCount() - 1 : Math.max(this.rangeStart(), Math.min(this.clip.keyframeCount() - 1, v));
  }

  void pressTimelineTrack(final MouseEvent e) {
    this.setPlaying(false);
    final float clickedKey = this.timelineTrack.xToKeyPos(e.getX());
    if(e.getY() >= 26 && this.clip != null) {
      final StudioCorrectionLayer.CorrectiveKeyframe hit = this.correctionLayer.findAt(clickedKey, this.timelineTrack.keyHitRadius());
      if(hit != null) {
        // Phase 9: Ctrl toggles, Shift selects a range, a plain click selects this key only (and keeps a multi-selection when it starts a group drag)
        final boolean modifier = e.isControlDown() || e.isShiftDown();
        if(modifier || !this.selectedKeys.contains(hit.keyPos)) {
          this.selectKey(hit.keyPos, e.isControlDown(), e.isShiftDown());
        }
        this.draggingKeyframe = modifier ? null : hit;
        if(this.draggingKeyframe != null) {
          this.dragStartPositions = new java.util.ArrayList<>(this.selectedKeys);
          this.dragGrabKey = hit.keyPos;
          this.dragUndoPushed = false;
          this.dragSnapshot = this.editorSnapshot();
        }
        this.setPlayheadKeyPos(hit.keyPos);
        return;
      }
    }
    this.draggingKeyframe = null;
    if(!e.isControlDown() && !e.isShiftDown() && !this.selectedKeys.isEmpty()) {
      this.selectedKeys.clear();
      this.selectionAnchor = null;
    }
    this.scrubTimeline(e.getX(), e.isShiftDown());
  }

  void dragTimelineTrack(final MouseEvent e) {
    if(this.draggingKeyframe != null && this.clip != null) {
      // group drag: the whole selection moves by the same offset (spacing preserved); a move that would collide or leave the clip is not applied (the keys stay at the last valid place)
      final float target = Math.max(0f, Math.min(this.clip.keyframeCount() - 1, this.timelineTrack.xToKeyPos(e.getX())));
      final float snapped = e.isShiftDown() ? Math.round(target) : StudioKeyOps.snap(target);
      final float delta = snapped - this.dragGrabKey;
      final EditorSnapshot orig = this.dragSnapshot;
      final StudioCorrectionLayer trial = orig.layer().copy();
      final StudioKeyOps.Result r = StudioKeyOps.move(trial, this.dragStartPositions, delta, this.clip.keyframeCount());
      if(r.ok()) {
        if(!this.dragUndoPushed) {
          this.undo.push(orig);
          this.redo.clear();
          this.dragUndoPushed = true;
        }
        final java.util.List<Float> moved = r.positions();
        this.correctionLayer.set(trial);
        this.selectedKeys.clear();
        this.selectedKeys.addAll(moved);
        this.selectionAnchor = this.selectedKeys.first();
        this.setPlayheadKeyPos(this.dragGrabKey + StudioKeyOps.snap(delta));
        this.autosave.playFromStart();
      } else if(Math.abs(delta) > 1e-4f) {
        this.say(r.message());
      }
    } else {
      this.scrubTimeline(e.getX(), e.isShiftDown());
    }
  }

  void releaseTimelineTrack() {
    this.draggingKeyframe = null;
    this.dragSnapshot = null;
  }

  boolean isTimelineKeySelected(final float keyPos) {
    return this.selectedKeys.contains(keyPos);
  }

  public void zoomToSelectionOrFit() {
    this.timelineTrack.zoomToSelectionOrFit(this.selectedKeys);
  }

  public StudioCorrectionLayer correctionLayer() {
    return this.correctionLayer;
  }

  public PreviewMode previewMode() {
    return this.previewMode;
  }

  public void setPreviewMode(final PreviewMode mode) {
    this.commitPendingFadeEdits();
    this.previewMode = mode;
    if(mode == PreviewMode.NATIVE) this.btnModeNative.setSelected(true);
    else if(mode == PreviewMode.CORRECTED) this.btnModeCorrected.setSelected(true);
    else this.btnModeBlended.setSelected(true);
    this.applyPlayheadPose();
  }

  public void insertOrUpdateCorrectiveKey() {
    if(this.clip == null) {
      return;
    }
    this.commitPendingFadeEdits();
    if(this.unverifiedDraftHere()) {
      this.say(UNVERIFIED_DRAFT_MESSAGE);
      this.notice(UNVERIFIED_DRAFT_MESSAGE);
      return;
    }
    if(this.scopeBox.getValue() == StudioCorrectionLayer.Scope.ROOT_TRANSLATION_ONLY && !this.clip.isBattle()) {
      this.say("Root translation only is for battle clips (a field correction already replays its root offset with the other scopes)");
      return;
    }
    final String blocked = this.authoringBlocked();
    if(blocked != null) {
      this.say(blocked);
      return;
    }
    // A draft hidden at this position (Original preview) is what the user asked to keep, not the pose on screen.
    if(!this.unsavedFrameEdits && this.retainedDraftAtPlayhead()) {
      this.showFrameDraft(StudioPose.parsePoseFields(this.rig, this.retainedDraft), editedList(this.retainedDraft));
    }
    this.forceUndoPoint();
    this.writeKeyAtPlayhead(this.selected);
    this.pendingGesture = null;
    final boolean clearsDraft = this.unsavedFrameEdits || this.retainedDraftAtPlayhead();
    this.unsavedFrameEdits = false;
    if(clearsDraft) {
      this.retainedDraft = null;
    }
    if(this.previewMode == PreviewMode.NATIVE) {
      this.applyPlayheadPose();
    }
    this.updateTimelineUi();
    this.say(String.format("Saved corrective keyframe at %.1f%s", this.playheadKeyPos, this.scopeBox.getValue() == StudioCorrectionLayer.Scope.ROOT_TRANSLATION_ONLY ? " (root translation only: no joint, no weapon)" : ""));
  }

  /**
   * The weapon mode a key is stored with. A root-translation-only key authors no weapon, so it is stored as NATIVE (no hand-relative values): in the game a hand-relative key would fade the production
   * hand reach and re-aim the holder hand. Every other scope keeps the selected weapon mode as before.
   */
  private void applyKeyWeaponMode(final StudioCorrectionLayer.CorrectiveKeyframe kf, final StudioPose nativeAtKey) {
    if(this.scopeBox.getValue() == StudioCorrectionLayer.Scope.ROOT_TRANSLATION_ONLY && !kf.hasWeaponPos && !kf.hasWeaponRot) {
      kf.weaponAttachMode = StudioCorrectionLayer.WeaponAttachMode.NATIVE;
      return;
    }
    kf.weaponAttachMode = this.selectedWeaponMode();
    if(kf.weaponAttachMode == StudioCorrectionLayer.WeaponAttachMode.HAND_RELATIVE && this.weapon != null) {
      if(this.fieldRoot()) {
        // the hand is where the displayed root puts it, not at the stored displacement
        final StudioCorrectionLayer.CorrectiveKeyframe scene = kf.copy();
        for(int k = 0; k < 3; k++) {
          scene.pose.rootOffset[k] += nativeAtKey.rootOffset[k];
        }
        scene.captureHandRelative(this.rig, this.weapon.handJoint);
        kf.handRelPos = scene.handRelPos;
        kf.handRelEuler = scene.handRelEuler;
      } else {
        kf.captureHandRelative(this.rig, this.weapon.handJoint);
      }
    }
  }

  private StudioCorrectionLayer.WeaponAttachMode selectedWeaponMode() {
    return this.weaponModeBox.getValue() != null ? this.weaponModeBox.getValue() : StudioCorrectionLayer.WeaponAttachMode.WORLD;
  }

  private static boolean authorsWeapon(final StudioCorrectionLayer.CorrectiveKeyframe kf) {
    return kf.hasWeaponPos || kf.hasWeaponRot || kf.weaponAttachMode == StudioCorrectionLayer.WeaponAttachMode.HAND_RELATIVE;
  }

  /**
   * Auto Key and K. The key is built from stored full-strength values with only the edited channels taken from the screen
   * ({@link StudioKeyCompose}); a new key keeps the channels the correction already drives at this position.
   */
  private void writeKeyAtPlayhead(final int selectedForScope) {
    final java.util.BitSet edited = this.editedChannels();
    final StudioCorrectionLayer.CorrectiveKeyframe found = this.correctionLayer.findAt(this.playheadKeyPos, 0.05f);
    final StudioCorrectionLayer.CorrectiveKeyframe existing = found == null ? null : found.copy();
    final float at = existing != null ? existing.keyPos : this.playheadKeyPos;
    final StudioPose nativeAtKey = new StudioPose(this.rig.jointCount);
    this.clip.sample(at, nativeAtKey);
    final StudioPose full = new StudioPose(this.rig.jointCount);
    this.evaluatePreview(PreviewMode.CORRECTED, at, nativeAtKey, full, 1f);
    this.clip.sample(this.playheadKeyPos, this.nativeSamplePose);
    final StudioPose storage = StudioKeyCompose.compose(existing, StudioKeyCompose.toStored(full, nativeAtKey, this.fieldRoot()),
      StudioKeyCompose.toStored(this.pose, this.nativeSamplePose, this.fieldRoot()), edited);
    final StudioCorrectionLayer.CorrectiveKeyframe[] around = existing != null ? null : StudioKeyCompose.around(this.correctionLayer, this.playheadKeyPos);
    final StudioCorrectionLayer.Scope scope = this.scopeBox.getValue();
    final StudioCorrectionLayer.CorrectiveKeyframe kf = this.correctionLayer.insertOrUpdate(
      this.playheadKeyPos, storage, nativeAtKey, this.rig, scope, this.regionBox.getValue(), selectedForScope);

    if(around != null && scope != StudioCorrectionLayer.Scope.ROOT_TRANSLATION_ONLY && scope != StudioCorrectionLayer.Scope.WEAPON_ONLY) {
      for(int j = 0; j < kf.activeJoints.length; j++) {
        kf.activeJoints[j] |= around[0].activeJoints[j] || around[1].activeJoints[j];
      }
      kf.hasRootOffset |= around[0].hasRootOffset || around[1].hasRootOffset;
      if(!this.clip.isBattle()) {
        kf.hasWeaponPos |= around[0].hasWeaponPos || around[1].hasWeaponPos;
        kf.hasWeaponRot |= around[0].hasWeaponRot || around[1].hasWeaponRot;
      }
    }

    // An untouched weapon keeps what is stored (or what its neighbours drive); it is not captured again from the screen.
    final boolean weaponEdited = this.touched.get(StudioKeyCompose.WEAPON_POS) || this.touched.get(StudioKeyCompose.WEAPON_ROT);
    final boolean rootOnly = scope == StudioCorrectionLayer.Scope.ROOT_TRANSLATION_ONLY && !kf.hasWeaponPos && !kf.hasWeaponRot;
    if(rootOnly || weaponEdited) {
      this.applyKeyWeaponMode(kf, nativeAtKey);
    } else if(existing != null) {
      if(this.selectedWeaponMode() != existing.weaponAttachMode) {
        this.applyKeyWeaponMode(kf, nativeAtKey);
      }
    } else if(around != null && (authorsWeapon(around[0]) || authorsWeapon(around[1]))) {
      final boolean first = authorsWeapon(around[0]) && (!authorsWeapon(around[1]) || this.playheadKeyPos - around[0].keyPos < around[1].keyPos - this.playheadKeyPos);
      final StudioCorrectionLayer.CorrectiveKeyframe near = first ? around[0] : around[1];
      kf.weaponAttachMode = near.weaponAttachMode;
      if(near.weaponAttachMode == StudioCorrectionLayer.WeaponAttachMode.HAND_RELATIVE) {
        if(around[0].weaponAttachMode == around[1].weaponAttachMode) {
          StudioKeyCompose.interpolateHandRelative(kf, around[0], around[1]);
        } else {
          kf.handRelPos = near.handRelPos.clone();
          kf.handRelEuler = near.handRelEuler.clone();
        }
      }
    } else {
      this.applyKeyWeaponMode(kf, nativeAtKey);
    }
    this.normaliseBattleKey(kf);
  }

  /** Test hook: the Scope box value (the Scope: dropdown in the edit row). */
  public void setScope(final StudioCorrectionLayer.Scope scope) {
    this.scopeBox.setValue(scope);
  }

  // ---- Phase 9: multi-key selection and range operations (every operation is one undo transaction; a refused operation changes nothing and records no undo step)

  /** The positions of the selected corrective keys (ascending). */
  public java.util.List<Float> selectedKeyPositions() {
    return new java.util.ArrayList<>(this.selectedKeys);
  }

  public void clearKeySelection() {
    this.selectedKeys.clear();
    this.selectionAnchor = null;
    this.updateTimelineUi();
  }

  public void selectAllKeys() {
    this.selectedKeys.clear();
    for(final StudioCorrectionLayer.CorrectiveKeyframe kf : this.correctionLayer.keyframes) {
      this.selectedKeys.add(kf.keyPos);
    }
    this.selectionAnchor = this.selectedKeys.isEmpty() ? null : this.selectedKeys.first();
    this.updateTimelineUi();
    this.say(this.selectedKeys.size() + " corrective key(s) selected");
  }

  /** Click semantics on a corrective key: plain click selects only it; Ctrl toggles it; Shift selects the range from the anchor (the last plain or Ctrl click). */
  public void selectKey(final float keyPos, final boolean ctrl, final boolean shift) {
    final StudioCorrectionLayer.CorrectiveKeyframe hit = this.correctionLayer.findAt(keyPos, StudioKeyOps.COLLISION);
    if(hit == null) {
      return;
    }
    final float p = hit.keyPos;
    if(shift && this.selectionAnchor != null) {
      final java.util.List<Float> range = StudioKeyOps.rangeBetween(this.correctionLayer, this.selectionAnchor, p);
      if(!ctrl) {
        this.selectedKeys.clear();
      }
      this.selectedKeys.addAll(range);
    } else if(ctrl) {
      if(!this.selectedKeys.remove(p)) {
        this.selectedKeys.add(p);
      }
      this.selectionAnchor = p;
    } else {
      this.selectedKeys.clear();
      this.selectedKeys.add(p);
      this.selectionAnchor = p;
    }
    this.updateTimelineUi();
  }

  private void pruneSelection() {
    this.selectedKeys.removeIf(p -> this.correctionLayer.findAt(p, StudioKeyOps.COLLISION) == null);
    if(this.selectionAnchor != null && this.correctionLayer.findAt(this.selectionAnchor, StudioKeyOps.COLLISION) == null) {
      this.selectionAnchor = this.selectedKeys.isEmpty() ? null : this.selectedKeys.first();
    }
  }

  /** The keys an operation acts on: the selection, or the key at the playhead when nothing is selected. */
  java.util.List<Float> operandKeys() {
    if(!this.selectedKeys.isEmpty()) {
      return new java.util.ArrayList<>(this.selectedKeys);
    }
    final StudioCorrectionLayer.CorrectiveKeyframe at = this.correctionLayer.findAt(this.playheadKeyPos, StudioKeyOps.COLLISION);
    return at == null ? java.util.List.of() : java.util.List.of(at.keyPos);
  }

  /** Runs an all-or-nothing layer operation as ONE undo transaction (the undo step is recorded only when it succeeded). */
  private StudioKeyOps.Result transact(final java.util.function.Function<StudioCorrectionLayer, StudioKeyOps.Result> op, final boolean selectResult) {
    if(this.clip == null) {
      return new StudioKeyOps.Result(false, "No animation loaded", java.util.List.of(), 0, 0, 0);
    }
    final EditorSnapshot before = this.editorSnapshot();
    final StudioKeyOps.Result r = op.apply(this.correctionLayer);
    if(r.ok()) {
      this.undo.push(before);
      if(this.undo.size() > 200) {
        this.undo.removeLast();
      }
      this.redo.clear();
      this.lastEditNanos = 0;
      this.unsavedFrameEdits = false;
      if(selectResult) {
        this.selectedKeys.clear();
        this.selectedKeys.addAll(r.positions());
        this.selectionAnchor = this.selectedKeys.isEmpty() ? null : this.selectedKeys.first();
      }
      this.applyPlayheadPose();
      this.autosave.playFromStart();
    }
    this.say(r.message());
    return r;
  }

  public StudioKeyOps.Result deleteSelectedKeys() {
    final java.util.List<Float> ops = this.operandKeys();
    final StudioKeyOps.Result r = this.transact(l -> StudioKeyOps.delete(l, ops), false);
    if(r.ok()) {
      this.selectedKeys.clear();
      this.selectionAnchor = null;
      this.updateTimelineUi();
    }
    return r;
  }

  public void deleteCorrectiveKey() {
    this.deleteSelectedKeys();
  }

  public StudioKeyOps.Result copySelectedKeys() {
    final java.util.List<Float> ops = this.operandKeys();
    if(this.clip == null || ops.isEmpty()) {
      final StudioKeyOps.Result r = new StudioKeyOps.Result(false, "Copy: no corrective key selected (select keys, or put the playhead on one)", java.util.List.of(), 0, 0, 0);
      this.say(r.message());
      return r;
    }
    this.keyClipboard = StudioKeyOps.copy(this.correctionLayer, ops, this.rig);
    final String msg = String.format("Copied %d corrective key(s), span %.1f", this.keyClipboard.keys().size(), this.keyClipboard.span());
    this.say(msg);
    this.updateTimelineUi();
    return StudioKeyOps.Result.ok(msg, ops, ops.size());
  }

  public void copyCorrectiveKey() {
    this.copySelectedKeys();
  }

  /** Pastes the copied keys with the earliest one on the playhead (spacing preserved). A key already there refuses the paste; nothing is overwritten silently. */
  public StudioKeyOps.Result pasteKeys() {
    final StudioKeyOps.Clipboard cb = this.keyClipboard;
    final float at = this.playheadKeyPos;
    final int n = this.clip == null ? 0 : this.clip.keyframeCount();
    return this.transact(l -> StudioKeyOps.paste(l, cb, at, n, this.rig), true);
  }

  public void pasteCorrectiveKey() {
    this.pasteKeys();
  }

  public StudioKeyOps.Result duplicateSelectedKeys(final float offset) {
    final java.util.List<Float> ops = this.operandKeys();
    final int n = this.clip == null ? 0 : this.clip.keyframeCount();
    return this.transact(l -> StudioKeyOps.duplicate(l, ops, offset, n), true);
  }

  public StudioKeyOps.Result moveSelectedKeys(final float delta) {
    final java.util.List<Float> ops = this.operandKeys();
    final int n = this.clip == null ? 0 : this.clip.keyframeCount();
    return this.transact(l -> StudioKeyOps.move(l, ops, delta, n), true);
  }

  private Float askNumber(final String title, final String header, final String label, final String initial) {
    final TextInputDialog dlg = new TextInputDialog(initial);
    dlg.setTitle(title);
    dlg.setHeaderText(header);
    dlg.setContentText(label);
    final java.util.Optional<String> s = dlg.showAndWait();
    if(s.isEmpty()) {
      return null;
    }
    try {
      return Float.parseFloat(s.get().trim());
    } catch(final NumberFormatException e) {
      this.say("Invalid number: " + s.get());
      return null;
    }
  }

  private void duplicateCorrectiveKeyDialog() {
    if(this.clip == null) {
      return;
    }
    final java.util.List<Float> ops = this.operandKeys();
    if(ops.isEmpty()) {
      this.say("Duplicate: no corrective key selected");
      return;
    }
    final float span = ops.get(ops.size() - 1) - ops.get(0);
    final Float off = this.askNumber("Duplicate Corrective Keys", "Duplicate " + ops.size() + " key(s) shifted by N keys (half keys allowed, may be negative). Existing keys are never overwritten.", "Offset (keys):", String.valueOf(Math.max(1f, (float)Math.ceil(span + 0.001f))));
    if(off != null) {
      this.duplicateSelectedKeys(off);
    }
  }

  private void moveKeysDialog() {
    if(this.clip == null) {
      return;
    }
    final java.util.List<Float> ops = this.operandKeys();
    if(ops.isEmpty()) {
      this.say("Move: no corrective key selected");
      return;
    }
    final Float off = this.askNumber("Move Corrective Keys", "Move " + ops.size() + " key(s) by N keys (half keys allowed, may be negative). Spacing is kept; a collision or leaving the clip refuses the move.", "Offset (keys):", "1");
    if(off != null) {
      this.moveSelectedKeys(off);
    }
  }

  // ---- Phase 9: range pose adjustment

  private int[] adjustJoints(final boolean region) {
    final java.util.List<Integer> js = new java.util.ArrayList<>();
    if(region && this.regionBox.getValue() != null) {
      for(int j = 0; j < this.rig.jointCount; j++) {
        if(this.regionBox.getValue().containsJoint(this.rig.names[j])) {
          js.add(j);
        }
      }
    } else if(this.selected >= 0 && this.selected < this.rig.jointCount) {
      js.add(this.selected);
    }
    return js.stream().mapToInt(Integer::intValue).toArray();
  }

  /** What the adjustment would touch, without changing anything (a dry run on a copy of the layer). */
  public StudioKeyOps.Result previewAdjustment(final int[] joints, final float[] deltaDeg) {
    return StudioKeyOps.adjust(this.correctionLayer.copy(), this.operandKeys(), joints, deltaDeg, this.rig, this.limits.isSelected());
  }

  /** Applies a relative rotation to the given joints across the selected keys as one undo transaction. */
  public StudioKeyOps.Result adjustSelectedKeys(final int[] joints, final float[] deltaDeg) {
    final java.util.List<Float> ops = this.operandKeys();
    final boolean lim = this.limits.isSelected();
    return this.transact(l -> StudioKeyOps.adjust(l, ops, joints, deltaDeg, this.rig, lim), false);
  }

  /** "Nudge Joint Rotation..." dialog: plain-English inputs; the counts of what will change are shown (live) before anything is applied. */
  private void adjustDialog() {
    if(this.clip == null) {
      return;
    }
    if(this.operandKeys().isEmpty()) {
      this.say("Nudge Joint Rotation: select one or more of your keys first");
      return;
    }
    final Spinner<Double> sx = new Spinner<>(-180.0, 180.0, 0.0, 1.0);
    final Spinner<Double> sy = new Spinner<>(-180.0, 180.0, 0.0, 1.0);
    final Spinner<Double> sz = new Spinner<>(-180.0, 180.0, 0.0, 1.0);
    final ComboBox<String> target = new ComboBox<>();
    target.getItems().setAll("The joint selected in the skeleton", "Every joint of the chosen body region");
    target.setValue("The joint selected in the skeleton");
    for(final Spinner<Double> sp : java.util.List.of(sx, sy, sz)) {
      sp.setEditable(true);
      sp.setPrefWidth(90);
    }
    sx.setTooltip(tip("Bend (degrees). Added to the joint's X angle on every selected key. Positive and negative turn opposite ways."));
    sy.setTooltip(tip("Twist (degrees) along the bone. Applied to every selected key."));
    sz.setTooltip(tip("Sideways swing (degrees). Applied to every selected key."));
    target.setTooltip(tip("Which joints to rotate. The body region is the 'Selected body region' box in the Keys toolbar."));
    final Label summary = new Label();
    final Runnable refresh = () -> {
      final int[] js = this.adjustJoints(target.getValue().startsWith("Every"));
      final float[] d = {sx.getValue().floatValue(), sy.getValue().floatValue(), sz.getValue().floatValue()};
      final StudioKeyOps.Result pre = this.previewAdjustment(js, d);
      summary.setText(pre.ok() ? String.format("Will change %d joint value(s) on %d key(s)%s. No keys are added; weapon and root are untouched.", pre.joints(), pre.keys(), pre.skippedKeys() > 0 ? " (" + pre.skippedKeys() + " selected key(s) skipped: they do not use these joints)" : "") : pre.message());
    };
    for(final Spinner<Double> sp : java.util.List.of(sx, sy, sz)) {
      sp.valueProperty().addListener((o, a, b) -> refresh.run());
    }
    target.valueProperty().addListener((o, a, b) -> refresh.run());
    refresh.run();
    final javafx.scene.layout.GridPane grid = new javafx.scene.layout.GridPane();
    grid.setHgap(8);
    grid.setVgap(6);
    grid.addRow(0, new Label("Rotate:"), target);
    grid.addRow(1, new Label("Bend (X):"), sx);
    grid.addRow(2, new Label("Twist (Y):"), sy);
    grid.addRow(3, new Label("Swing (Z):"), sz);
    grid.add(summary, 0, 4, 2, 1);
    final Alert a = mkAlert(Alert.AlertType.CONFIRMATION, "", ButtonType.OK, ButtonType.CANCEL);
    a.setHeaderText("Nudge Joint Rotation on the selected keys (Undo restores them)");
    a.getDialogPane().setContent(grid);
    if(a.showAndWait().orElse(ButtonType.CANCEL) != ButtonType.OK) {
      return;
    }
    final int[] js = this.adjustJoints(target.getValue().startsWith("Every"));
    this.adjustSelectedKeys(js, new float[] {sx.getValue().floatValue(), sy.getValue().floatValue(), sz.getValue().floatValue()});
  }

  /** The compact "Keys" menu: every multi-key operation lives here instead of a permanent row of buttons. */
  private javafx.scene.control.MenuButton buildKeysMenuButton() {
    final javafx.scene.control.MenuButton mb = new javafx.scene.control.MenuButton("Keys");
    mb.setTooltip(tip("Work with several of your keys at once: select, copy, paste, duplicate, move, delete, nudge joint rotation, or import a saved pose. Every action can be undone with Ctrl+Z."));
    final java.util.function.BiFunction<String, String, MenuItem> mk = (label, tip) -> {
      final Label l = new Label(label);
      Tooltip.install(l, tip(tip));
      return new javafx.scene.control.CustomMenuItem(l, true);
    };
    final MenuItem all = mk.apply("Select All Keys  (Ctrl+A)", "Selects every key you made on this animation, so you can copy, move or nudge them together.");
    all.setOnAction(e -> this.selectAllKeys());
    final MenuItem none = mk.apply("Clear Selection  (Esc)", "Deselects all keys. Nothing is changed.");
    none.setOnAction(e -> this.clearKeySelection());
    final MenuItem copy = mk.apply("Copy Selected Keys  (Ctrl+C)", "Copy");
    copy.setOnAction(e -> this.copySelectedKeys());
    copy.disableProperty().bind(this.btnCopyKey.disableProperty());
    final MenuItem paste = mk.apply("Paste at Playhead  (Ctrl+V)", "Paste");
    paste.setOnAction(e -> this.pasteKeys());
    paste.disableProperty().bind(this.btnPasteKey.disableProperty());
    final MenuItem dup = mk.apply("Duplicate...  (Ctrl+D)", "Makes a copy of the selected keys a number of keys later (or earlier). The originals stay. Refuses if the copies would overlap existing keys or leave the animation.");
    dup.setOnAction(e -> this.duplicateCorrectiveKeyDialog());
    dup.disableProperty().bind(this.btnDupKey.disableProperty());
    final MenuItem move = mk.apply("Move...  (Alt+Left / Alt+Right nudges)", "Slides the selected keys earlier or later by the same amount, keeping the gaps between them. Refuses if they would overlap other keys or leave the animation.");
    move.setOnAction(e -> this.moveKeysDialog());
    move.disableProperty().bind(this.btnMoveKeys.disableProperty());
    final MenuItem del = mk.apply("Delete Selected Keys  (Delete)", "Deletes the selected keys. Those frames go back to the original animation. Ctrl+Z brings them back.");
    del.setOnAction(e -> this.deleteSelectedKeys());
    del.disableProperty().bind(this.btnDeleteKey.disableProperty());
    final MenuItem nudge = mk.apply("Nudge Joint Rotation...", "Turns chosen joints by the same amount on every selected key, e.g. lift an arm a little throughout a move. Only keys that already use that joint change; no keys are added.");
    nudge.setOnAction(e -> this.adjustDialog());
    nudge.disableProperty().bind(this.btnAdjust.disableProperty());
    final MenuItem applyC = mk.apply("Apply Contacts to Keyframes...", "Writes the planted feet and anchored hands into your animation as ordinary corrections on the selected keys or across the playback range. You see how many keys change before confirming. Only the joints of the held limbs change.");
    applyC.setOnAction(e -> this.contactPanel.applyContactsDialog());
    applyC.disableProperty().bind(this.contactPanel.applyDisabledProperty());
    final MenuItem imp = mk.apply("Import Saved Pose at Playhead...  (Ctrl+I)", "Loads a saved pose file (*.pose.json) as one key at the playhead. Only the part chosen in Scope is taken. The pose must be for the same character.");
    imp.setOnAction(e -> this.importPoseDialog());
    imp.disableProperty().bind(this.btnImportPose.disableProperty());
    final MenuItem fit = mk.apply("Zoom Timeline to Fit / Selection  (0 or F)", "Zooms the timeline to show the whole animation, or just the selected keys.");
    fit.setOnAction(e -> this.zoomToSelectionOrFit());
    mb.getItems().addAll(all, none, new SeparatorMenuItem(), copy, paste, dup, move, del, new SeparatorMenuItem(), nudge, applyC, imp, new SeparatorMenuItem(), fit);
    return mb;
  }

  // ---- Phase 9: static pose import

  /**
   * Imports a saved {@code *.pose.json} as a corrective key at the playhead. The pose must be for the loaded rig and character; only what the Scope covers is taken (everything else stays the baseline's), and the
   * key is addressed to the loaded clip exactly like a key made in the editor, so the baseline identity is unchanged. A key already at the playhead is replaced only when {@code replace} is true.
   */
  public StudioKeyOps.Result importPoseFile(final Path file, final boolean replace) {
    if(this.clip == null) {
      final StudioKeyOps.Result r = new StudioKeyOps.Result(false, "Import refused: load an animation first (a pose imports as a corrective key at the playhead)", java.util.List.of(), 0, 0, 0);
      this.say(r.message());
      return r;
    }
    final String blockedImport = this.authoringBlocked();
    if(blockedImport != null) {
      final StudioKeyOps.Result r = new StudioKeyOps.Result(false, "Import refused: " + blockedImport, java.util.List.of(), 0, 0, 0);
      this.say(r.message());
      return r;
    }
    final String text;
    try {
      text = Files.readString(file);
    } catch(final IOException e) {
      final StudioKeyOps.Result r = new StudioKeyOps.Result(false, "Import refused: cannot read " + file.getFileName() + ": " + e.getMessage(), java.util.List.of(), 0, 0, 0);
      this.say(r.message());
      return r;
    }
    return this.importPoseText(text, String.valueOf(file.getFileName()), replace);
  }

  /** The import itself for a pose document already in memory ({@code label} names its source in messages): shared by Import Pose and the explicit import of a live capture. */
  StudioKeyOps.Result importPoseText(final String text, final String label, final boolean replace) {
    final StudioCorrectionLayer.Scope scope = this.scopeBox.getValue();
    if(scope == StudioCorrectionLayer.Scope.ROOT_TRANSLATION_ONLY && !this.clip.isBattle()) {
      final StudioKeyOps.Result r = new StudioKeyOps.Result(false, "Import refused: Root translation only is for battle clips", java.util.List.of(), 0, 0, 0);
      this.say(r.message());
      return r;
    }
    final StudioPose base = new StudioPose(this.rig.jointCount);
    this.clip.sample(this.playheadKeyPos, base);
    final StudioKeyOps.Import imp = StudioKeyOps.importPose(this.rig, text, base, scope, this.regionBox.getValue(), this.selected, this.clip.isBattle());
    if(!imp.result().ok()) {
      this.say(imp.result().message());
      return imp.result();
    }
    final float at = this.playheadKeyPos;
    final boolean exists = this.correctionLayer.findAt(at, StudioKeyOps.COLLISION) != null;
    if(exists && !replace) {
      final StudioKeyOps.Result r = new StudioKeyOps.Result(false, String.format("Import refused: a corrective key already exists at %.1f (nothing was changed; delete it or move the playhead)", at), java.util.List.of(), 0, 0, 0);
      this.say(r.message());
      return r;
    }
    return this.transact(l -> {
      final StudioCorrectionLayer.CorrectiveKeyframe kf = l.insertOrUpdate(at, StudioKeyCompose.toStored(imp.composite(), base, this.fieldRoot()), base, this.rig, scope, this.regionBox.getValue(), this.selected);
      this.applyKeyWeaponMode(kf, base);
      this.normaliseBattleKey(kf);
      return StudioKeyOps.Result.ok(String.format("Imported %s as a corrective key at %.1f (scope: %s)", label, at, scope.label), java.util.List.of(kf.keyPos), 1);
    }, true);
  }

  private void importPoseDialog() {
    if(this.clip == null) {
      this.say("Import Pose: load an animation first");
      return;
    }
    final FileChooser fc = new FileChooser();
    fc.setTitle("Import Pose as Corrective Key at the Playhead");
    fc.getExtensionFilters().add(new FileChooser.ExtensionFilter("LOD Character Studio pose (*.pose.json)", "*.pose.json", "*.json"));
    if(Files.isDirectory(this.saveDir)) {
      fc.setInitialDirectory(this.saveDir.toFile());
    }
    final java.io.File chosen = fc.showOpenDialog(this.root.getScene() != null ? this.root.getScene().getWindow() : null);
    if(chosen == null) {
      return;
    }
    boolean replace = false;
    if(this.correctionLayer.findAt(this.playheadKeyPos, StudioKeyOps.COLLISION) != null) {
      final Alert a = mkAlert(Alert.AlertType.CONFIRMATION, String.format("A corrective key already exists at %.1f. Replace it with the imported pose (scope: %s)? Undo restores it.", this.playheadKeyPos, this.scopeBox.getValue().label), ButtonType.OK, ButtonType.CANCEL);
      a.setHeaderText("Replace existing key?");
      if(a.showAndWait().orElse(ButtonType.CANCEL) != ButtonType.OK) {
        this.say("Import cancelled: existing key kept");
        return;
      }
      replace = true;
    }
    this.importPoseFile(chosen.toPath(), replace);
  }

  public void resetFrameToNative() {
    if(this.clip == null) {
      return;
    }
    this.forceUndoPoint();
    this.correctionLayer.removeAt(this.playheadKeyPos, 0.05f);
    // an unverified older draft goes only through Discard draft
    final boolean clearsDraft = (this.unsavedFrameEdits || this.retainedDraftAtPlayhead()) && !unverified(this.retainedDraft);
    this.unsavedFrameEdits = false;
    if(clearsDraft) {
      this.retainedDraft = null;
    }
    this.applyPlayheadPose();
    this.say(String.format("Cleared the corrective key at frame %.1f: back to the loaded %s baseline", this.playheadKeyPos, this.clip.isProduction() ? "PRODUCTION" : "NATIVE"));
  }

  private boolean retainedDraftAtPlayhead() {
    return this.retainedDraft != null && this.retainedDraft.has("key_pos")
      && this.retainedDraft.get("key_pos").getAsFloat() == this.playheadKeyPos;
  }

  boolean hasRetainedDraftAway() {
    return this.clip != null && !this.unsavedFrameEdits && this.retainedDraft != null && this.retainedDraft.has("key_pos");
  }

  Float retainedDraftKeyPos() {
    return this.retainedDraft != null && this.retainedDraft.has("key_pos") ? this.retainedDraft.get("key_pos").getAsFloat() : null;
  }

  static String formatDraftKeyPos(final float keyPos) {
    if(Math.abs(keyPos - Math.round(keyPos)) <= 1e-6f) {
      return String.format(java.util.Locale.ROOT, "%.1f", keyPos);
    }
    String s = String.format(java.util.Locale.ROOT, "%.4f", keyPos);
    while(s.endsWith("0") && !s.endsWith(".0")) {
      s = s.substring(0, s.length() - 1);
    }
    if(Math.abs(Float.parseFloat(s) - Math.round(keyPos)) <= 1e-6f) {
      return Float.toString(keyPos);
    }
    return s;
  }

  public boolean returnToRetainedDraft() {
    if(this.clip == null || this.retainedDraft == null || !this.retainedDraft.has("key_pos")) {
      return false;
    }
    this.setPlaying(false);
    final float exactPos = this.retainedDraft.get("key_pos").getAsFloat();
    if(this.previewMode == PreviewMode.NATIVE) {
      this.setPreviewMode(PreviewMode.BLENDED);   // Original preview hides drafts
    }
    this.setPlayheadKeyPos(exactPos);
    this.say("Returned to retained frame draft at key " + formatDraftKeyPos(exactPos));
    return true;
  }

  public boolean discardFrameDraft() {
    if(this.clip == null || (!this.unsavedFrameEdits && this.retainedDraft == null)) {
      return false;
    }
    this.forceUndoPoint();
    this.unsavedFrameEdits = false;
    this.retainedDraft = null;
    this.applyPlayheadPose();
    this.updateTimelineUi();
    this.autosave.playFromStart();
    this.say("Discarded unsaved frame draft");
    return true;
  }

  void setDraftConflictAnswerForTest(final java.util.function.Supplier<DraftConflictChoice> answer) {
    this.draftConflictAnswerForTest = answer;
  }

  String draftNoticeTextForTest() {
    return this.unsavedLabel.getText();
  }

  boolean returnToDraftVisibleForTest() {
    return this.btnReturnToDraft.isVisible();
  }

  boolean discardDraftVisibleForTest() {
    return this.btnDiscardDraft.isVisible();
  }

  private DraftConflictChoice askAboutRetainedDraftConflict(final float retainedPos) {
    if(this.draftConflictAnswerForTest != null) {
      return this.draftConflictAnswerForTest.get();
    }
    if(this.root.getScene() == null || this.root.getScene().getWindow() == null || !this.root.getScene().getWindow().isShowing()) {
      return DraftConflictChoice.CANCEL;
    }
    final ButtonType ret = new ButtonType("Return to draft", javafx.scene.control.ButtonBar.ButtonData.YES);
    final ButtonType disc = new ButtonType("Discard draft and edit here", javafx.scene.control.ButtonBar.ButtonData.NO);
    final Alert alert = mkAlert(Alert.AlertType.CONFIRMATION,
      "An unsaved frame draft is retained at key " + formatDraftKeyPos(retainedPos)
        + ". Return to it, discard it to edit key " + formatDraftKeyPos(this.playheadKeyPos) + ", or cancel?",
      ret, disc, ButtonType.CANCEL);
    alert.initOwner(this.root.getScene().getWindow());
    alert.setTitle("Retained Frame Draft");
    alert.setHeaderText("Retained frame draft at key " + formatDraftKeyPos(retainedPos));
    final ButtonType answer = alert.showAndWait().orElse(ButtonType.CANCEL);
    return answer == ret ? DraftConflictChoice.RETURN_TO_DRAFT
      : answer == disc ? DraftConflictChoice.DISCARD_AND_EDIT : DraftConflictChoice.CANCEL;
  }

  public void setPlayheadKeyPos(final float keyPos) {
    if(this.clip == null) {
      return;
    }
    final int last = this.clip.keyframeCount() - 1;
    this.retainedDraft = this.frameDraft();
    this.playheadKeyPos = Math.max(0f, Math.min(last, keyPos));
    this.unsavedFrameEdits = false;
    this.applyPlayheadPose();
  }

  private void showFrameDraft(final StudioPose draft, final com.google.gson.JsonArray edited) {
    this.basis = null;
    this.touched = new java.util.BitSet();
    this.pose.set(this.basis().shown());
    this.overlayDraft(draft, edited);
    this.captureActiveHandRelative();
    this.shownPose = this.pose.copy();
    this.dirty = true;
    this.unsavedFrameEdits = true;
  }

  private static boolean samePose(final StudioPose a, final StudioPose b) {
    if(a.ground != b.ground || !close(a.rootOffset, b.rootOffset, 1e-5f) || !close(a.weaponPos, b.weaponPos, 1e-5f) || !close(a.weaponEuler, b.weaponEuler, 1e-3f)) {
      return false;
    }
    for(int j = 0; j < a.euler.length; j++) {
      if(!close(a.euler[j], b.euler[j], 1e-3f)) {
        return false;
      }
    }
    return true;
  }

  private static boolean close(final float[] a, final float[] b, final float tolerance) {
    return Math.abs(a[0] - b[0]) <= tolerance && Math.abs(a[1] - b[1]) <= tolerance && Math.abs(a[2] - b[2]) <= tolerance;
  }

  private void applyPlayheadPose() {
    if(this.clip == null) {
      return;
    }
    this.parkFrameDraft();
    this.basis = null;
    this.touched = new java.util.BitSet();
    this.pendingGesture = null;
    this.samplingClip = true;
    try {
      this.clip.sample(this.playheadKeyPos, this.nativeSamplePose);
      this.pose.set(this.basis().shown());
      // Redrawing the frame a draft belongs to (preview or blend change) must keep showing the draft.
      final boolean draftHere = !this.playing && this.previewMode != PreviewMode.NATIVE && this.retainedDraftAtPlayhead();
      if(draftHere) {
        // a held older draft lists no channels, so none of it reaches the working pose (see drawnPose)
        this.overlayDraft(StudioPose.parsePoseFields(this.rig, this.retainedDraft), editedList(this.retainedDraft));
      }
      this.captureActiveHandRelative();
      this.markDirty();
      this.unsavedFrameEdits = draftHere;
      if(this.ikMode && this.activeIkLimb != null) {
        this.initIkLimbFromPose(this.activeIkLimb);
      }
    } finally {
      this.samplingClip = false;
    }
    this.shownPose = this.pose.copy();
    this.refreshControls();
    this.updateTimelineUi();
  }

  /** Captures the current pose's weapon transform relative to the weapon's primary hand joint. */
  private void captureActiveHandRelative() {
    if(this.weapon == null || this.rig == null) {
      this.hasActiveHandRelative = false;
      return;
    }
    final int h = this.rig.indexOf(this.weapon.handJoint);
    if(h < 0) {
      this.hasActiveHandRelative = false;
      return;
    }
    final Matrix3f[] r = this.rig.rotations(this.pose.euler);
    final Vector3f[] p = this.rig.positions(r);
    final Vector3f shift = this.pose.ground
      ? StudioCorrectionLayer.CorrectiveKeyframe.computeGroundShift(this.rig, r, p, this.pose.rootOffset)
      : new Vector3f(this.pose.rootOffset[0], this.pose.rootOffset[1], this.pose.rootOffset[2]);
    final Vector3f handWorldPos = new Vector3f(p[h]).add(shift);
    final Matrix3f handInv = new Matrix3f(r[h]).transpose();
    final Vector3f relP = handInv.transform(new Vector3f(this.pose.weaponPos[0], this.pose.weaponPos[1], this.pose.weaponPos[2]).sub(handWorldPos));
    final Matrix3f wRot = StudioRig.eulerMatrix(this.pose.weaponEuler[0], this.pose.weaponEuler[1], this.pose.weaponEuler[2]);
    final Matrix3f relR = new Matrix3f(handInv).mul(wRot);
    this.activeHandRelPos[0] = relP.x;
    this.activeHandRelPos[1] = relP.y;
    this.activeHandRelPos[2] = relP.z;
    final float[] relE = StudioRig.eulerAngles(relR);
    System.arraycopy(relE, 0, this.activeHandRelEuler, 0, 3);
    this.hasActiveHandRelative = true;
  }

  /** Applies the captured hand-relative weapon offset to {@code this.pose} using the already-computed body {@code rot} and {@code pos}. */
  private void applyActiveHandRelative(final Matrix3f[] bodyRot, final Vector3f[] bodyPos) {
    if(!this.hasActiveHandRelative || this.weapon == null || this.rig == null) {
      return;
    }
    final int h = this.rig.indexOf(this.weapon.handJoint);
    if(h < 0) {
      return;
    }
    final Vector3f wp = bodyRot[h].transform(new Vector3f(this.activeHandRelPos[0], this.activeHandRelPos[1], this.activeHandRelPos[2])).add(bodyPos[h]);
    final Matrix3f wr = new Matrix3f(bodyRot[h]).mul(StudioRig.eulerMatrix(this.activeHandRelEuler[0], this.activeHandRelEuler[1], this.activeHandRelEuler[2]));
    final float[] we = StudioRig.eulerAngles(wr);
    this.pose.weaponPos[0] = wp.x;
    this.pose.weaponPos[1] = wp.y;
    this.pose.weaponPos[2] = wp.z;
    this.pose.weaponEuler[0] = we[0];
    this.pose.weaponEuler[1] = we[1];
    this.pose.weaponEuler[2] = we[2];
  }

  static StudioClip readClip(final StudioRig rig, final StudioWeapon weapon, final Path file) throws IOException {
    final StudioClip loaded = StudioClip.parse(rig, Files.readString(file));
    StudioProjectIO.validateEditableClip(loaded);
    if(loaded.isProduction()) {
      // a production baseline is only used when its capture identity is intact and compatible with the loaded rig, prop and the native clip next to it
      StudioClip nativeSibling = null;
      final Path sibling = ProductionBaseline.siblingFile(file);
      if(Files.isRegularFile(sibling) && !sibling.equals(file)) {
        try {
          nativeSibling = StudioClip.parse(rig, Files.readString(sibling));
        } catch(final RuntimeException ignored) { }
      }
      final ProductionBaseline.Check check = ProductionBaseline.validate(loaded, rig, weapon, nativeSibling, null);
      if(!check.ok()) {
        throw new IOException("Incompatible or stale production baseline: " + String.join("; ", check.errors()));
      }
    }
    return loaded;
  }

  public boolean loadClip(final Path file) throws IOException {
    final StudioClip loaded = readClip(this.rig, this.weapon, file);
    if(!this.allowDocumentReplacement("open another animation")) {
      return false;
    }
    this.installClipFile(file, loaded);
    return true;
  }

  void installClipFile(final Path file, final StudioClip loaded) {
    this.installClip(loaded, true);
    this.clipFile = file;
    this.projectBaselineRefs = BaselineRefs.of(loaded, file);
    this.document.saved(this.authoringState());
    this.refreshDocumentTitle();
    this.battlePanel.refresh();
    this.say("Loaded animation " + file.getFileName() + " (" + loaded.keyframeCount() + " keys" + (loaded.isProduction() ? ", PRODUCTION baseline" : "") + ")");
  }

  /**
   * Switches the loaded battle clip between its NATIVE and PRODUCTION baseline (the sibling file). The clip identity must be the same native animation. Authored correction keys are kept exactly as they are
   * (they are absolute values on their active joints and weapon); only what the unedited joints and the weapon baseline show changes. Undo history is cleared because it refers to the old baseline.
   *
   * @return true if the baseline was switched
   */
  public boolean switchBaseline(final boolean production) {
    if(this.clip == null || this.clipFile == null) {
      this.say("No clip file loaded: the baseline sibling is unknown");
      return false;
    }
    if(production == this.clip.isProduction()) {
      return true;
    }
    final Path target = ProductionBaseline.siblingFile(this.clipFile);
    if(!Files.isRegularFile(target) || target.equals(this.clipFile)) {
      this.say("No " + (production ? "production" : "native") + " baseline file next to " + this.clipFile.getFileName());
      return false;
    }
    final StudioClip other;
    try {
      other = StudioClip.parse(this.rig, Files.readString(target));
    } catch(final Exception ex) {
      this.say("Baseline switch failed: " + ex.getMessage());
      return false;
    }
    final StudioClip nat = production ? this.clip : other, prod = production ? other : this.clip;
    if(!other.keyframeFingerprint.equals(this.clip.keyframeFingerprint) || !other.clipSha.equals(this.clip.clipSha) || other.keyframeCount() != this.clip.keyframeCount()) {
      this.say("Baseline switch refused: the other file is not the same native animation (identity differs)");
      return false;
    }
    if(!java.util.Objects.equals(other.calibrationFingerprint(), this.clip.calibrationFingerprint())) {
      this.say("Baseline switch refused: the files record different calibration identities. Open the other animation separately.");
      return false;
    }
    if(production) {
      final ProductionBaseline.Check check = ProductionBaseline.validate(other, this.rig, this.weapon, nat, null);
      if(!check.ok()) {
        this.say("Baseline switch refused: " + String.join("; ", check.errors()));
        return false;
      }
    } else if(prod.isProduction() && other.isProduction()) {
      this.say("Baseline switch refused: the sibling is not a native clip");
      return false;
    }
    // This is a comparison inside the document. Keep its authored layer and frame draft.
    this.parkFrameDraft();
    this.playing = false;
    this.clip = other;
    if(this.diagnosticsPanel != null) {
      this.diagnosticsPanel.documentChanged();
    }
    if(this.importedPanel != null) {
      this.importedPanel.syncClip(this.clip);
    }
    this.clipFile = target;
    this.projectBaselineRefs = BaselineRefs.of(other, target);
    this.undo.clear();
    this.redo.clear();
    this.applyPlayheadPose();
    this.autosave.playFromStart();
    this.battlePanel.refresh();
    this.say("Baseline switched to " + (production ? "PRODUCTION" : "NATIVE") + "; " + this.correctionLayer.keyframes.size() + " authored key(s) kept unchanged");
    return true;
  }

  public void loadClip(final StudioClip loaded) {
    this.installClip(loaded, true);
    this.document.saved(this.authoringState());
    this.refreshDocumentTitle();
  }

  private void installClip(final StudioClip loaded, final boolean clearRecovery) {
    this.autosave.stop();
    if(clearRecovery) {
      this.clearRecovery();
    }
    this.clipFile = null;
    this.projectBaselineRefs = null;
    this.recoveryOriginal = "";
    this.currentProjectFile = null;
    this.projectFileRevision = null;
    this.selectedKeys.clear();
    this.selectionAnchor = null;
    this.playing = false;
    this.lastPlaybackNanos = 0;
    this.clip = loaded;
    this.loopBox.setSelected(false);
    if(this.diagnosticsPanel != null) {
      this.diagnosticsPanel.documentChanged();
    }
    if(this.importedPanel != null) {
      this.importedPanel.syncClip(this.clip);
    }
    this.correctionLayer.keyframes.clear();
    this.playheadKeyPos = 0f;
    this.unsavedFrameEdits = false;
    this.retainedDraft = null;
    final int last = Math.max(0, loaded.keyframeCount() - 1);
    this.rangeStartSpin.setValueFactory(new SpinnerValueFactory.IntegerSpinnerValueFactory(0, last, 0));
    this.rangeEndSpin.setValueFactory(new SpinnerValueFactory.IntegerSpinnerValueFactory(0, last, last));
    this.correctionLayer.blendOutStart = last;
    this.correctionLayer.blendOutEnd = last;
    this.refreshBlendControls();
    this.applyPlayheadPose();
    this.battlePanel.refresh();
    if(!this.windowLayout.isTimelineCollapsedExplicit()) {
      this.setTimelineCollapsed(false, false);
    }
    this.undo.clear();
    this.redo.clear();
    this.applyExperienceMode();
  }

  void chooseAndLoadClip() {
    final FileChooser fc = new FileChooser();
    fc.setTitle("Load LOD Character Studio Animation");
    fc.getExtensionFilters().add(new FileChooser.ExtensionFilter("LOD Character Studio Animation (*.anim.json, *.clip.json)", "*.anim.json", "*.clip.json"));
    if(Files.isDirectory(this.saveDir)) {
      fc.setInitialDirectory(this.saveDir.toFile());
    }
    final java.io.File chosen = fc.showOpenDialog(this.root.getScene() != null ? this.root.getScene().getWindow() : null);
    if(chosen != null) {
      try {
        this.loadClip(chosen.toPath());
      } catch(final Exception ex) {
        this.say("Animation load failed: " + ex.getMessage());
      }
    }
  }

  CheckBox blendRangeBoxForTest() {
    return this.blendRangeBox;
  }

  void tickPlayback(final long now) {
    if(!this.playing || this.clip == null) {
      this.lastPlaybackNanos = 0;
      return;
    }
    if(this.lastPlaybackNanos == 0) {
      this.lastPlaybackNanos = now;
      return;
    }
    final double dt = Math.min(0.1, (now - this.lastPlaybackNanos) / 1_000_000_000.0);
    this.lastPlaybackNanos = now;
    final int startKey = this.rangeStart();
    final int endKey = this.rangeEnd();
    if(endKey <= startKey) {
      this.setPlaying(false);
      return;
    }
    this.parkFrameDraft();
    if(this.playheadKeyPos < startKey) {
      this.playheadKeyPos = startKey;
    }
    this.playheadKeyPos += (float)(dt * this.clip.fps * this.playbackSpeed);
    if(this.playheadKeyPos >= endKey) {
      if(this.loopBox.isSelected()) {
        this.playheadKeyPos = startKey + ((this.playheadKeyPos - startKey) % (endKey - startKey));
      } else {
        this.playheadKeyPos = endKey;
        this.playing = false;
      }
    }
    this.applyPlayheadPose();
  }

  private void parkFrameDraft() {
    if(this.unsavedFrameEdits) {
      this.retainedDraft = this.frameDraft();
      this.unsavedFrameEdits = false;
    }
  }

  private void scrubTimeline(final double mouseX, final boolean snapToKey) {
    if(this.clip == null) {
      return;
    }
    float target = this.timelineTrack.xToKeyPos(mouseX);
    if(snapToKey) {
      target = Math.round(target);
    }
    this.setPlayheadKeyPos(target);
  }

  private void syncPoseToActiveKeyframe(final boolean edited) {
    if(this.clip != null && !this.playing && !this.samplingClip) {
      if(this.shownPose != null && samePose(this.pose, this.shownPose)) {
        return;   // a display change, a click without movement: nothing was edited
      }
      final StudioPose before = this.shownPose;
      final java.util.BitSet changed = before == null ? new java.util.BitSet() : StudioKeyCompose.differing(this.pose, before);
      this.shownPose = this.pose.copy();
      if(this.unverifiedDraftHere()) {
        this.refuseEdit(before, UNVERIFIED_DRAFT_MESSAGE);
        return;
      }
      if(this.previewMode == PreviewMode.NATIVE) {
        // Editing over what Original preview hides would overwrite it.
        final boolean hiddenDraft = !this.unsavedFrameEdits && this.retainedDraftAtPlayhead();
        if(hiddenDraft || this.autoKeyBox.isSelected() && this.correctionLayer.findAt(this.playheadKeyPos, 0.05f) != null) {
          this.applyPlayheadPose();
          this.notice("Original preview shows the untouched animation, so this change was not applied. Switch Preview to Full Strength or Blended to edit "
            + (hiddenDraft ? "your uncommitted draft." : "your correction here."));
          return;
        }
      }
      // A partly blended value cannot be stored as shown, so the whole edit is refused: never half of it.
      if(changed.intersects(this.basis().locked())) {
        this.refuseEdit(before, (this.previewMode == PreviewMode.NATIVE
          ? "Original preview hides a correction on what you changed"
          : "What you changed is showing a partly blended correction")
          + ", so the change was not applied. Switch Preview to Full Strength to edit it.");
        return;
      }
      this.touched.or(changed);
      this.pendingGesture = null;
      if(edited && this.autoKeyBox.isSelected() && this.authoringBlocked() == null) {
        // Modified Joints marks the selection only when it was itself edited
        final boolean selectionEdited = this.selected == WEAPON
          ? this.touched.get(StudioKeyCompose.WEAPON_POS) || this.touched.get(StudioKeyCompose.WEAPON_ROT)
          : this.selected >= 0 && this.touched.get(StudioKeyCompose.JOINTS + this.selected);
        this.writeKeyAtPlayhead(selectionEdited ? this.selected : -1);
        final boolean clearsDraft = this.unsavedFrameEdits || this.retainedDraftAtPlayhead();
        this.unsavedFrameEdits = false;
        if(clearsDraft) {
          this.retainedDraft = null;
        }
      } else {
        if(this.hasRetainedDraftAway()) {
          if(this.handlingRetainedDraftConflict) {
            return;
          }
          this.handlingRetainedDraftConflict = true;
          try {
            final float retainedPos = this.retainedDraft.get("key_pos").getAsFloat();
            final DraftConflictChoice choice = this.askAboutRetainedDraftConflict(retainedPos);
            if(choice == DraftConflictChoice.RETURN_TO_DRAFT) {
              this.returnToRetainedDraft();
              return;
            }
            if(choice == DraftConflictChoice.DISCARD_AND_EDIT) {
              this.forceUndoPoint();
              this.retainedDraft = null;
              this.unsavedFrameEdits = true;
            } else {
              this.applyPlayheadPose();
              this.notice("A frame draft is retained at key " + formatDraftKeyPos(retainedPos) + ". Return to it or discard it before editing another frame.");
              this.updateTimelineUi();
              return;
            }
          } finally {
            this.handlingRetainedDraftConflict = false;
          }
        } else {
          this.unsavedFrameEdits = true;
        }
      }
      this.autosave.playFromStart();
      this.updateTimelineUi();
    }
  }

  /** Puts back the pose, contacts, weapon grips and undo/redo steps as they were before the edit, and says what to do instead. */
  private void refuseEdit(final StudioPose before, final String message) {
    this.editRefused = true;
    if(before != null) {
      this.pose.set(before);
    }
    final EditorSnapshot gesture = this.pendingGesture;
    if(gesture != null && this.undo.peek() == gesture) {
      this.undo.pop();
      this.redo.clear();
      this.redo.addAll(this.pendingRedo);
      this.contacts.set(gesture.contacts());
      this.weaponConstraint.set(gesture.constraint());
      this.lastEditNanos = 0;
    }
    this.pendingGesture = null;
    this.captureActiveHandRelative();
    this.shownPose = this.pose.copy();
    this.dirty = true;
    if(this.ikMode && this.activeIkLimb != null) {
      this.initIkLimbFromPose(this.activeIkLimb);
    }
    this.refreshControls();
    this.refreshWeaponConstraintControls();
    this.say(message);
    this.notice(message);
  }

  private void updateTimelineUi() {
    if(!this.playing && !this.samplingClip) {
      this.refreshDocumentTitle();
    }
    final boolean hasClip = this.clip != null;
    final boolean multi = hasClip && this.clip.keyframeCount() > 1;
    this.btnFirst.setDisable(!multi);
    this.btnPrevKey.setDisable(!multi);
    this.btnPrevFrame.setDisable(!multi);
    this.btnPlay.setDisable(!multi);
    this.btnNextFrame.setDisable(!multi);
    this.btnNextKey.setDisable(!multi);
    this.btnLast.setDisable(!multi);
    this.loopBox.setDisable(!multi);
    this.speedBox.setDisable(!multi);
    this.rangeStartSpin.setDisable(!multi);
    this.rangeEndSpin.setDisable(!multi);
    this.timelineTrack.zoom().setDisable(!multi);
    // Save needs a file to write to; until then Save As is the way (Ctrl+S opens it too).
    this.btnSaveAnim.setDisable(!hasClip || this.currentProjectFile == null);
    this.menuSave.setDisable(!hasClip || this.currentProjectFile == null);
    this.btnSaveAs.setDisable(!hasClip);
    this.menuSaveAs.setDisable(!hasClip);
    this.btnExportCorr.setDisable(!hasClip);
    this.btnResetNative.setDisable(!hasClip);
    this.weaponModeBox.setDisable(!hasClip || this.weapon == null);
    this.btnInsertKey.setDisable(!hasClip);
    this.pruneSelection();
    final boolean hasOperand = hasClip && !this.operandKeys().isEmpty();
    this.btnDeleteKey.setDisable(!hasOperand);
    this.btnCopyKey.setDisable(!hasOperand);
    this.btnPasteKey.setDisable(!hasClip || this.keyClipboard == null || this.keyClipboard.isEmpty());
    this.btnDupKey.setDisable(!hasOperand);
    this.btnMoveKeys.setDisable(!hasOperand);
    this.btnAdjust.setDisable(!hasOperand);
    this.btnImportPose.setDisable(!hasClip);
    this.selectionLabel.setText(this.selectedKeys.isEmpty()
      ? (hasClip ? "No keys selected (click a key; Ctrl toggles, Shift selects a range)" : "")
      : this.selectedKeys.size() + " key(s) selected: " + String.format("%.1f..%.1f", this.selectedKeys.first(), this.selectedKeys.last()));
    this.timelineTrack.ensurePlayheadVisible();
    this.btnResetFrame.setDisable(!hasClip);
    this.btnPlay.setText(this.playing ? "Pause" : "Play");

    if(this.unsavedFrameEdits) {
      this.unsavedLabel.setText(unverified(this.retainedDraft)
        ? "Older draft at key " + formatDraftKeyPos(this.playheadKeyPos) + ": view only, cannot be added as a correction"
        : "Frame draft at key " + formatDraftKeyPos(this.playheadKeyPos) + " · " + this.btnInsertKey.getText() + " (K)");
      showNode(this.btnReturnToDraft, false);
      showNode(this.btnDiscardDraft, true);
    } else if(this.hasRetainedDraftAway()) {
      final float retainedPos = this.retainedDraft.get("key_pos").getAsFloat();
      this.unsavedLabel.setText("Retained frame draft at key " + formatDraftKeyPos(retainedPos)
        + " (current playhead: " + formatDraftKeyPos(this.playheadKeyPos) + ")");
      showNode(this.btnReturnToDraft, true);
      showNode(this.btnDiscardDraft, true);
    } else {
      this.unsavedLabel.setText("");
      showNode(this.btnReturnToDraft, false);
      showNode(this.btnDiscardDraft, false);
    }

    final String rigName = this.rig.rigDir.getFileName() != null ? this.rig.rigDir.getFileName().toString() : this.rig.rigDir.toString();
    final String shaShort = this.rig.sourceSha.length() > 8 ? this.rig.sourceSha.substring(0, 8) : this.rig.sourceSha;
    final String weaponName = this.weapon != null ? this.weapon.name : "None";
    if(!hasClip) {
      this.timeLabel.setText("Static pose (no animation loaded)");
      this.provenanceLabel.setText(String.format("Character: %s  |  Rig: %s (%s)  |  Weapon: %s  |  Mode: Static Pose",
        this.rig.character, rigName, shaShort, weaponName));
    } else {
      final int nearestKey = Math.round(this.playheadKeyPos);
      final boolean isNativeKey = Math.abs(this.playheadKeyPos - nearestKey) < 0.05f;
      final int tick = Math.round(this.playheadKeyPos * 2f);
      final float t = this.playheadKeyPos / this.clip.fps;
      final float dur = this.clip.durationSec();
      final int pct = Math.round(this.correctionLayer.blendWeightAt(this.playheadKeyPos) * 100f);
      if(this.clip.isBattle()) {
        this.timeLabel.setText(String.format("Key %.2f/%d (%s)  |  %.2fs/%.2fs preview  |  Blend %d%%",
          this.playheadKeyPos, this.clip.keyframeCount() - 1,
          Math.abs(this.playheadKeyPos - nearestKey) <= 1e-4f ? "Key sample" : "Interpolated", t, dur, pct));
      } else {
        this.timeLabel.setText(String.format("Key %d/%d (%s)  |  Tick %d/%d  |  %.2fs/%.2fs  |  Blend %d%%",
          nearestKey, this.clip.keyframeCount() - 1, isNativeKey ? "Native Key" : "Interpolated",
          tick, this.clip.totalFrames, t, dur, pct));
      }
      if(this.mode != ExperienceMode.ADVANCED) {
        this.timeLabel.setText(String.format("%s  |  Key %d of %d  |  %.2fs of %.2fs", this.friendlyClipName(), nearestKey, this.clip.keyframeCount() - 1, t, dur));
      }
      final String cutScene = this.clip.isBattle()
        ? ("Battle" + (this.clip.additionId.isEmpty() ? "" : " (" + this.clip.additionId + ")"))
        : (this.clip.cut >= 0 ? ("Cut " + this.clip.cut + (this.clip.scene >= 0 ? " Scene " + this.clip.scene : "")) : "Cut —");
      final String slotStr = this.clip.slot >= 0 ? (this.clip.isBattle() ? "BattleSlot " : "Slot ") + this.clip.slot : "Slot —";
      final String srcFile = this.clip.nativeAnimFile.isEmpty() ? "—" : Path.of(this.clip.nativeAnimFile).getFileName().toString();
      final String modelFp = !this.clip.nativeModelSha.isEmpty() ? this.clip.nativeModelSha.substring(0, Math.min(8, this.clip.nativeModelSha.length())) : shaShort;
      this.provenanceLabel.setText(String.format("Domain: %s  |  Char: %s  |  Model: %s  |  %s  |  %s (%s)  |  Key: %d  |  Rig: %s (%s)  |  Weapon: %s  |  Corrective Keys: %d",
        this.clip.domain, this.rig.character, modelFp, cutScene, slotStr, srcFile, nearestKey, rigName, shaShort, weaponName, this.correctionLayer.keyframes.size())
        + "  |  Project: " + (this.currentProjectFile == null ? "(not saved yet)" : this.currentProjectFile.getFileName().toString()));
    }
    this.updateScopeEffect();
    this.timelineTrack.redraw();
  }

  /** The raw project write (no overwrite policy; used by tests and by the checked Save paths). Returns whether the file was written. */
  boolean saveProjectFile(final Path target, final boolean announce) {
    if(this.clip == null) return false;
    try {
      StudioProjectIO.writeProject(this.rig, this.clip, this.correctionLayer, this.weapon, this.weaponConstraint, BaselineRefs.of(this.clip, this.clipFile), this.contacts, target);
      if(announce) this.say("Saved project " + target.getFileName());
      return true;
    } catch(final IOException e) {
      this.say("Project save failed: " + e.getMessage());
      return false;
    }
  }

  /** The project file Save writes to (set by Load Project and by a successful Save As), or null while the project has never been saved or loaded. */
  public Path currentProjectFile() {
    return this.currentProjectFile;
  }

  /**
   * Phase 9 / TD-13. Writes the project to {@code target} only when the file does not exist or {@code overwrite} is true; a refused write changes nothing. A successful write makes {@code target} the
   * current project file (what plain Save writes to).
   */
  public boolean saveProjectChecked(final Path target, final boolean overwrite) {
    try {
      final String expected = overwrite ? (this.isCurrentProject(target) ? this.projectFileRevision : AuthoringFile.read(target).revision()) : "";
      return this.saveProjectChecked(target, expected);
    } catch(final IOException e) {
      this.say("Project save failed: " + e.getMessage());
      return false;
    }
  }

  private boolean isCurrentProject(final Path target) {
    return this.currentProjectFile != null && this.currentProjectFile.toAbsolutePath().normalize().equals(target.toAbsolutePath().normalize());
  }

  boolean saveProjectChecked(final Path target, final String expected) {
    if(this.clip == null) {
      return false;
    }
    this.commitPendingFadeEdits();
    try {
      this.projectFileRevision = StudioProjectIO.saveProjectDocument(this.rig, target, expected, this.projectDocument());
      this.currentProjectFile = target;
      this.document.saved(this.authoringState());
      this.autosave.stop();
      this.clearRecovery();
      this.say("Saved project " + target.toAbsolutePath());
      if(this.importedPanel != null && !this.correctionLayer.keyframes.isEmpty()) {
        this.importedPanel.savedCorrection(this.clip);
      }
      this.updateTimelineUi();
      return true;
    } catch(final IOException | RuntimeException e) {
      this.say("Project save failed: " + e.getMessage());
      return false;
    }
  }

  /** Save (Ctrl+S): rewrites the current project file; with none yet it is Save As, so a project is never written to a default name silently. */
  public boolean saveProject() {
    if(this.clip == null) {
      return false;
    }
    if(this.currentProjectFile == null) {
      return this.saveProjectAs();
    }
    return this.saveProjectChecked(this.currentProjectFile, true);
  }

  static Path normalizeProjectPath(final Path chosen) {
    return StudioProjectDialogs.normalizeProjectPath(chosen);
  }

  static Path normalizeAuthoringPath(final Path chosen, final String extension) {
    return StudioProjectDialogs.normalizeAuthoringPath(chosen, extension);
  }

  Window documentWindow() {
    return this.root.getScene() == null ? null : this.root.getScene().getWindow();
  }


  /** Save As (Ctrl+Shift+S): chooser, then an explicit replace confirmation when the chosen file exists. */
  public boolean saveProjectAs() {
    return this.projectDialogs.saveProjectAs();
  }


  /** Loads a project: embedded baseline clip + authored keys, then re-links the baseline files it was authored against so the Native / Production selector keeps working (unresolvable references are reported, never trusted). */
  void openSelectedProject(final Path file) {
    this.openProject(file, ProjectSource.PROJECT, false, true);
  }

  void openRecoverySnapshot(final Path file, final boolean previous) {
    this.openProject(file, previous ? ProjectSource.PREVIOUS : ProjectSource.INTERRUPTED, true, true);
  }

  String projectDestinationRevision(final Path file) throws IOException {
    return this.isCurrentProject(file) ? this.projectFileRevision : AuthoringFile.read(file).revision();
  }

  public boolean loadProjectFile(final Path projectFile) {
    return this.openProject(projectFile, false);
  }

  private enum ProjectSource { PROJECT, INTERRUPTED, PREVIOUS }

  private record ProjectCandidate(StudioDocumentAssets.Context context, StudioProjectIO.LoadedProject project, StudioWeaponConstraint constraint, StudioContacts contacts,
                                  BaselineRefs.Resolution baseline, StudioProjectIO.Draft draft, String revision,
                                  Path source, String originalProject) { }

  private ProjectCandidate readProject(final Path path, final ProjectSource source) throws IOException {
    final AuthoringFile.Read read = AuthoringFile.read(path);
    final var json = StudioProjectIO.decode(read.bytes());
    if(StudioDocumentAssets.number(json, "version") != StudioProjectIO.VERSION
      || !StudioProjectIO.PROJECT_FORMAT.equals(StudioDocumentAssets.string(json, "format"))) {
      throw new IOException("Expected an editable .animproj.json project. Use Import Game Correction for a runtime correction.");
    }
    final var identity = StudioDocumentAssets.object(json, "recovery");
    if(source == ProjectSource.INTERRUPTED && identity.isEmpty()) {
      throw new IOException("This file is not an interrupted-session snapshot.");
    }
    if(source == ProjectSource.PROJECT && (!identity.isEmpty() || path.getFileName().toString().endsWith(".previous"))) {
      throw new IOException("Open this backup using Recover Previous Project or Recover Interrupted Session.");
    }
    final StudioDocumentAssets assets = new StudioDocumentAssets(this.rig, this.weapon, this.blockingTexture);
    final StudioDocumentAssets.Context context = assets.context(json, StudioDocumentAssets.object(json, "clip"));
    final String weaponProblem = StudioProjectIO.weaponIdentityProblem(json, context.weapon());
    if(weaponProblem != null) {
      throw new IOException(weaponProblem);
    }
    final StudioWeaponConstraint constraint = new StudioWeaponConstraint();
    final StudioContacts contacts = new StudioContacts();
    final StudioProjectIO.LoadedProject project = StudioProjectIO.parseProject(context.rig(), json, path, constraint, contacts);
    if(json.has("domain") && !StudioDocumentAssets.string(json, "domain").equals(project.clip().domain)) {
      throw new IOException("The project and its embedded animation specify different domains.");
    }
    if(!project.clip().character.isEmpty() && !project.clip().character.equalsIgnoreCase(context.rig().character)) {
      throw new IOException("The project and its embedded animation specify different characters.");
    }
    if(project.clip().isProduction()) {
      final ProductionBaseline.Check check = ProductionBaseline.validate(project.clip(), context.rig(), context.weapon(), null, null);
      if(!check.ok()) {
        throw new IOException("Incompatible saved production baseline: " + String.join("; ", check.errors()));
      }
    }
    final String original = source == ProjectSource.PREVIOUS ? path.getFileName().toString().replaceFirst("\\.previous$", "")
      : StudioDocumentAssets.string(identity, "original_project");
    final BaselineRefs.Resolution baseline = BaselineRefs.resolve(context.rig(), context.weapon(), project.clip(), project.baselineRefs(), path,
      project.baselineRefs() == null ? java.util.List.of() : assets.clips(context.rig(), project.clip().domain, path));
    return new ProjectCandidate(context, project, constraint, contacts, baseline, StudioProjectIO.parseDraft(context.rig(), json, project.clip()),
      read.revision(), path, original);
  }

  boolean openProject(final Path projectFile, final boolean recovery) {
    return this.openProject(projectFile, recovery, false);
  }

  boolean openProject(final Path projectFile, final boolean recovery, final boolean confirmRecovery) {
    return this.openProject(projectFile, recovery ? ProjectSource.INTERRUPTED : ProjectSource.PROJECT, confirmRecovery, false);
  }

  private boolean openProject(final Path projectFile, final ProjectSource source, final boolean confirmRecovery, final boolean ui) {
    final boolean recovery = source != ProjectSource.PROJECT;
    try {
      ProjectCandidate candidate;
      try {
        candidate = this.readProject(projectFile, source);
      } catch(final IOException | RuntimeException e) {
        if(source != ProjectSource.INTERRUPTED || !Files.isRegularFile(AuthoringFile.backup(projectFile))) {
          throw e;
        }
        candidate = this.readProject(AuthoringFile.backup(projectFile), source);
      }
      if(confirmRecovery && !this.projectDialogs.confirmRecovery(candidate.source(), candidate.originalProject(), candidate.project().layer().keyframes.size(), source == ProjectSource.PREVIOUS)) {
        return false;
      }
      if(!this.allowDocumentReplacement(recovery ? "recover an editing session" : "open another project")) {
        return false;
      }
      if(!recovery && this.isCurrentProject(projectFile) && !candidate.revision().equals(this.projectFileRevision)) {
        // Save in the transition dialog may have replaced the candidate itself.
        candidate = this.readProject(projectFile, source);
      }
      final ProjectCandidate ready = candidate;
      this.installDocument(ready.context(), v -> v.installProject(ready, recovery));
      return true;
    } catch(final Exception e) {
      final String message = "Project open failed. " + e.getMessage();
      if(ui) this.projectDialogs.showDocumentFailure(message);
      else this.say(message);
      return false;
    }
  }

  void installDocument(final StudioDocumentAssets.Context context, final java.util.function.Consumer<PoseStudioView> install) throws Exception {
    if(context.rig() == this.rig && context.weapon() == this.weapon) {
      install.accept(this);
    } else if(this.contextSwitcher != null) {
      this.contextSwitcher.switchDocument(context.rig(), context.weapon(), install);
    } else {
      throw new IOException("This window cannot open a document for a different character, rig or weapon.");
    }
  }

  private void installProject(final ProjectCandidate candidate, final boolean recovery) {
      final StudioProjectIO.LoadedProject lp = candidate.project();
      this.installClip(lp.clip(), !recovery || !candidate.source().equals(this.recoveryFile));
      this.correctionLayer.set(lp.layer());
      this.weaponConstraint.set(candidate.constraint());
      this.contacts.set(candidate.contacts());
      this.reconcileContactConflicts();
      this.refreshBlendControls();
      final BaselineRefs.Resolution res = candidate.baseline();
      this.clipFile = res.clipFile();
      this.projectBaselineRefs = lp.baselineRefs();
      this.recoveryOriginal = candidate.originalProject();
      this.currentProjectFile = recovery ? null : candidate.source();
      this.projectFileRevision = recovery ? null : candidate.revision();
      this.selectedKeys.clear();
      this.selectionAnchor = null;
      this.setPlayheadKeyPos(candidate.draft() == null ? 0 : candidate.draft().key());
      if(candidate.draft() != null) {
        this.restoreProjectDraft(candidate.draft());
      }
      if(recovery) {
        this.document.saved(null);
      } else {
        this.document.saved(this.authoringState());
      }
      this.autosave.stop();
      this.battlePanel.refresh();
      this.updateTimelineUi();
      this.say((recovery ? "Recovered session. Use Save As to write a project. " : "Loaded project ") + candidate.source().getFileName() + ", " + this.correctionLayer.keyframes.size() + " key(s)"
        + (res.clipFile() != null ? "; baseline selector linked to " + res.clipFile().getFileName() : "; baseline selector unavailable")
        + (res.notes().isEmpty() ? "" : " (" + String.join("; ", res.notes()) + ")"));
      if(unverified(this.retainedDraft)) {
        this.say(UNVERIFIED_DRAFT_MESSAGE);
        this.notice(UNVERIFIED_DRAFT_MESSAGE);
      }
  }

  private com.google.gson.JsonObject projectDocument() {
    final var doc = StudioProjectIO.projectJson(this.rig, this.clip, this.correctionLayer, this.weapon, this.weaponConstraint,
      this.projectBaselineRefs, this.contacts);
    final var draft = this.frameDraft();
    if(draft != null) {
      doc.add("frame_draft", draft);
    }
    return doc;
  }

  Path recoveryDirectory() {
    return this.launchDir.resolve("recovery");
  }

  void snapshotForRecovery() {
    if(this.disposed || this.clip == null) {
      return;
    }
    final AuthoringState state = this.authoringState();
    if(!this.document.dirty(state)) {
      this.clearRecovery();
      return;
    }
    if(state.equals(this.recoveredState)) {
      return;
    }
    try {
      if(this.recoveryFile == null) {
        this.recoveryFile = this.recoveryDirectory().resolve(this.rig.character + "-" + java.util.UUID.randomUUID() + ".animproj.json");
      }
      final var doc = this.projectDocument();
      final var identity = new com.google.gson.JsonObject();
      identity.addProperty("rig", this.rig.rigDir.toRealPath().toString());
      identity.addProperty("rig_fingerprint", this.rig.rigFingerprint);
      identity.addProperty("weapon_sha256", this.weapon == null ? "" : this.weapon.manifestSha256);
      if(this.currentProjectFile != null) {
        identity.addProperty("original_project", this.currentProjectFile.toAbsolutePath().toString());
      } else if(!this.recoveryOriginal.isEmpty()) {
        identity.addProperty("original_project", this.recoveryOriginal);
      }
      doc.add("recovery", identity);
      this.recoveryRevision = StudioProjectIO.saveProjectDocument(this.rig, this.recoveryFile, this.recoveryRevision, doc);
      this.recoveredState = state;
    } catch(final IOException | RuntimeException e) {
      this.say("Recovery snapshot failed: " + e.getMessage());
    }
  }

  private void clearRecovery() {
    if(this.recoveryFile != null) {
      try {
        if(!this.recoveryRevision.isEmpty()) {
          AuthoringFile.removeRecovery(this.recoveryFile, this.recoveryRevision);
        }
      } catch(final IOException e) {
        this.say("Could not remove recovery snapshot: " + e.getMessage());
      }
      this.recoveryFile = null;
      this.recoveryRevision = "";
      this.recoveredState = null;
    }
  }



  boolean recoverPreviousProject(final Path previous) {
    return this.openProject(previous, ProjectSource.PREVIOUS, false, false);
  }



  boolean importGameCorrection(final Path file, final boolean ui) {
    try {
      final var json = StudioProjectIO.decode(AuthoringFile.read(file).bytes());
      if(StudioDocumentAssets.number(json, "version") != StudioProjectIO.VERSION
        || !StudioProjectIO.CORRECTION_FORMAT.equals(StudioDocumentAssets.string(json, "format"))) {
        throw new IOException("Expected a runtime .animcorr.json correction. Use Open Project for editable projects.");
      }
      final StudioDocumentAssets assets = new StudioDocumentAssets(this.rig, this.weapon, this.blockingTexture);
      final StudioDocumentAssets.Context context = assets.context(json, json);
      final StudioDocumentAssets.Timeline timeline = assets.correctionTimeline(context, json, file);
      final ProductionBaseline.Reference reference = ProductionBaseline.liveReference(timeline.file(), context.rig(), context.weapon());
      final var layer = StudioProjectIO.importCorrection(context.rig(), reference.clip(), json, file);
      if(layer.keyframes.stream().anyMatch(key -> key.hasWeaponPos || key.hasWeaponRot)
        && (context.weapon() == null || !ReplaySupport.of(context.rig(), reference.clip(), context.weapon()).weapon())) {
        throw new IOException("The correction needs weapon adjustment support for its recorded weapon.");
      }
      final String scopeName = StudioDocumentAssets.string(json, "scope");
      final StudioCorrectionLayer.Scope scope = scopeName.isEmpty() ? null : StudioCorrectionLayer.Scope.valueOf(scopeName);
      if(!this.allowDocumentReplacement("import a game correction")) {
        return false;
      }
      this.installDocument(context, view -> {
        view.installClipFile(reference.file(), reference.clip());
        view.correctionLayer.set(layer);
        if(scope != null) {
          view.scopeBox.setValue(scope);
        }
        view.refreshBlendControls();
        view.setPlayheadKeyPos(0);
        view.document.saved(null);
        view.updateTimelineUi();
        view.autosave.playFromStart();
        view.say("Imported " + file.getFileName() + " into a new project (" + reference.label() + "). Use Save As to keep editing it later.");
      });
      return true;
    } catch(final Exception e) {
      final String message = "Game correction import failed. " + e.getMessage();
      if(ui) this.projectDialogs.showDocumentFailure(message);
      else this.say(message);
      return false;
    }
  }


  /**
   * What the user still has to do before the game uses an export. The game reads loose files for battle only, from the corrections folder
   * and the game character's folder inside it ({@code character}); everything else goes through a package.
   */
  static String exportUseText(final boolean imported, final boolean battle, final Path file, final Path configured, final String character) {
    return StudioProjectDialogs.exportUseText(imported, battle, file, configured, character);
  }

  /** Empty unless a frame draft exists, which no export contains. */
  String uncommittedDraftNote() {
    final var draft = this.clip == null ? null : this.frameDraft();
    return draft == null ? "" : "\n\nYour uncommitted draft at key " + formatDraftKeyPos(draft.get("key_pos").getAsFloat())
      + (unverified(draft) ? " is not included. It is an older view-only draft and cannot be committed."
        : " is not included. Return to it and press K to commit it, then export again.");
  }

  /** What Save As proposes: the open file's name, otherwise one naming the character, domain and native animation. */
  String suggestedProjectName() {
    return this.projectDialogs.suggestedProjectName();
  }

  static String projectFilename(final String character, final String animation, final StudioClip clip) {
    return StudioProjectDialogs.projectFilename(character, animation, clip);
  }

  static String correctionFilename(final String character, final String animation, final StudioClip clip) {
    return StudioProjectDialogs.correctionFilename(character, animation, clip);
  }



  static boolean inCorrectionsDirectory(final Path file, final Path configured) {
    return StudioProjectDialogs.inCorrectionsDirectory(file, configured);
  }

  /** The export itself, without dialogs: returns the confirmed result, or null (with the reason in the status line) when nothing was written. */
  public StudioProjectIO.ExportResult exportCorrectionTo(final Path out, final boolean overwrite) {
    try {
      final StudioProjectIO.ExportResult r = StudioProjectIO.exportCorrection(this.rig, this.clip, this.correctionLayer, this.weapon, this.scopeBox.getValue(), out, overwrite);
      this.say("Exported correction to " + r.file() + " (" + r.keyCount() + " key(s), " + r.bytes() + " bytes)");
      return r;
    } catch(final java.nio.file.FileAlreadyExistsException e) {
      this.say("Export refused: file exists (no overwrite): " + e.getMessage());
    } catch(final IOException e) {
      this.say("Export correction failed: " + e.getMessage());
    }
    return null;
  }

  private void confirmResetToNative() {
    if(this.clip == null) return;
    final Alert alert = mkAlert(Alert.AlertType.CONFIRMATION, "Delete all " + this.correctionLayer.keyframes.size() + " corrective keyframe(s)? The loaded " + (this.clip.isProduction() ? "PRODUCTION" : "NATIVE") + " baseline stays loaded."
      + (unverified(this.retainedDraft) ? " Your older view-only draft is kept." : ""), ButtonType.OK, ButtonType.CANCEL);
    alert.setTitle("Clear All Keys");
    if(alert.showAndWait().orElse(ButtonType.CANCEL) == ButtonType.OK) {
      this.clearAllKeys();
    }
  }

  /** Clear All Keys once confirmed. The question is about keys, so a held older draft stays: only Discard draft removes it. */
  void clearAllKeys() {
    this.forceUndoPoint();
    this.correctionLayer.keyframes.clear();
    this.unsavedFrameEdits = false;
    if(!unverified(this.retainedDraft)) {
      this.retainedDraft = null;
    }
    this.applyPlayheadPose();
    this.say("Cleared all corrective keys; the loaded " + (this.clip.isProduction() ? "PRODUCTION" : "NATIVE") + " baseline is unchanged");
  }

  private void writeClipFile(final Path target, final boolean announce) {
    if(this.clip == null) {
      return;
    }
    try {
      this.savedClipRevision = AuthoringFile.save(target, this.savedClipRevision, StudioProjectIO.encode(this.clip.toJson(this.rig)),
        bytes -> StudioClip.parse(this.rig, new String(bytes, java.nio.charset.StandardCharsets.UTF_8)));
      if(announce) {
        this.say("Saved animation " + target);
      }
    } catch(final IOException | RuntimeException e) {
      this.say("Animation write failed: " + e.getMessage());
    }
  }

  /** The one writer of pose files: Save Pose, Export Pose Copy and the session's working pose. */
  private boolean writeFile(final Path target, final boolean announce) {
    if(this.clip != null && this.unverifiedDraftHere()) {
      // the screen shows the held draft, which must not leave as an ordinary pose, and writing anything else would mislead
      this.say(UNVERIFIED_POSE_FILE_MESSAGE);
      this.notice(UNVERIFIED_POSE_FILE_MESSAGE);
      return false;
    }
    try {
      final boolean saved = target.equals(this.savedFile);
      final boolean working = target.equals(this.workingFile);
      final String expected = saved ? this.savedPoseRevision : working ? this.workingPoseRevision : "";
      final String revision = AuthoringFile.save(target, expected, StudioProjectIO.encode(this.pose.toJson(this.rig)),
        bytes -> StudioPose.parse(this.rig, new String(bytes, java.nio.charset.StandardCharsets.UTF_8)));
      if(saved) {
        this.savedPoseRevision = revision;
        if(this.clip == null) {
          this.document.saved(this.authoringState());
          this.refreshDocumentTitle();
        }
      } else if(working) {
        this.workingPoseRevision = revision;
      }
      if(announce) {
        this.say("Saved " + target);
      }
      return true;
    } catch(final IOException | RuntimeException e) {
      this.say("Write failed: " + e.getMessage());
      return false;
    }
  }

  private void loadSaved() {
    try {
      this.forceUndoPoint();
      this.pose.set(StudioPose.parse(this.rig, Files.readString(this.savedFile)));
      this.afterBulkChange("Loaded " + this.savedFile.getFileName());
    } catch(final Exception e) {
      this.say("Load failed: " + e.getMessage());
    }
  }

  private void export() {
    final Path out = this.saveDir.resolve("exports").resolve(this.rig.character + "." + DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").format(LocalDateTime.now()) + ".pose.json");
    if(this.writeFile(out, false) && this.writeFile(this.savedFile, false)) {
      this.say("Saved and exported " + out);
    }
  }

  String recentMessagesText() {
    return this.recentMessages.isEmpty() ? "No messages yet." : String.join("\n\n", this.recentMessages);
  }

  private void showRecentMessages() {
    final javafx.scene.control.TextArea text = new javafx.scene.control.TextArea(this.recentMessagesText());
    text.setEditable(false);
    text.setWrapText(true);
    text.setPrefSize(640, 360);
    final Alert box = mkAlert(Alert.AlertType.INFORMATION, "", ButtonType.CLOSE);
    box.initOwner(this.documentWindow());
    box.setTitle("Recent Messages");
    box.setHeaderText("Recent messages, newest first");
    box.getDialogPane().setContent(text);
    box.setResizable(true);
    box.show();
  }

  /** While the Package tab is on screen, re-reads what a running game has drawn: a first draw, a replacement or an exit. */
  private void pollGameStatus(final long now) {
    if(this.packagePanel == null || now - this.lastGameStatusCheck < 2_000_000_000L) {
      return;
    }
    this.lastGameStatusCheck = now;
    final var selected = this.inspectorTabs.getSelectionModel().getSelectedItem();
    final Window window = this.documentWindow();
    if(!this.windowLayout.isRightCollapsed() && selected != null && selected.getUserData() == InspectorTab.PACKAGE
        && window != null && window.isShowing() && !(window instanceof javafx.stage.Stage stage && stage.isIconified())) {
      this.packagePanel.poll();
    }
  }

  void say(final String text) {
    this.status.setText(text);
    if(text != null && (text.contains("refused") || text.startsWith("Nothing adjusted") || text.startsWith("No corrective keys") || text.contains("no corrective key selected"))) {
      this.notice(text);
    }
  }

  public void setMirror(final boolean on) {
    this.mirror.setSelected(on);
  }

  public void setLimits(final boolean on) {
    this.limits.setSelected(on);
  }

  /** Shows or hides the skeleton overlay (joint markers, bones and gizmo stay selectable through the UI only while visible). */
  public void setSkeletonVisible(final boolean on) {
    this.showSkeleton.setSelected(on);
    this.updateOverlay();
  }

  boolean loadSelectedBattleClip() {
    return this.battlePanel.loadSelectedBattleClip();
  }

  boolean selectBattleCharacterForTest(final String characterId) {
    return this.battlePanel.selectBattleCharacterForTest(characterId);
  }

  java.util.List<BattleAssetCatalog.BattleClipEntry> shownClipEntriesForTest() {
    return this.battlePanel.shownClipEntriesForTest();
  }

  public BattleAssetCatalog.BattleClipEntry shownClipEntry() {
    return this.battlePanel.shownClipEntry();
  }

  public boolean baselineSelectorEnabled() {
    return this.battlePanel.baselineSelectorEnabled();
  }

  Path battleClipFile() {
    return this.clipFile;
  }

  boolean canSwitchBattleContext() {
    return this.contextSwitcher != null;
  }

  void setBattleGrounding(final boolean preserveY) {
    this.pose.ground = !preserveY;
    if(this.clip != null) {
      for(final StudioClip.Keyframe kf : this.clip.keyframes) {
        kf.pose.ground = !preserveY;
      }
    }
    if(this.shownPose != null) {
      this.shownPose.ground = !preserveY;   // a display setting, not a pose edit
    }
    this.markDirty();
    this.say(preserveY ? "Battle root Y preserved (grounding off)" : "Floor grounding enabled");
  }

  void refreshBattleTrajectory() {
    this.updateTrajectoryOverlay();
    this.markDirty();
  }

}

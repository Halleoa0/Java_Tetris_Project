package game;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.List;
import java.util.Random;
import settings.Settings;


public final class Game {

    // NEXT 블록 개수
    public static final int PREVIEW_COUNT = 4;

    // 락 딜레이 최대 15ms
    private static final int MAX_LOCK_RESETS = 15;

    public final Board board = new Board();
    private final Random random = new Random();

    // bag은 7종 블록을 섞어 담고, queue는 다음 블록의 순서를 보관한다.
    // Deque<T>는 양쪽에서 넣고 꺼내는 FIFO, LIFO 자류구조이다.
    // 우리는 앞쪽에서 블록을 빼고, 뒷쪽에서 블록을 넣기 위해 사용한다.
    private final Deque<Tetromino> bag = new ArrayDeque<>(), queue = new ArrayDeque<>();

    public Tetromino active, held; // 현재 블록, Hold 블록
    public int x, y, rotation; // x, y는 격자 원점 (블록을 격자 이미지 안에 정확히 넣기 위함)
    public int dropCount = 0; // 쌓은 블록 수
    public float pps, timer = 0.0f; // Pieces Per Second - 초당 쌓은 블록
    public boolean startCal = false; // pps를 계산하기 위한 bool타입 변수 (블록을 처음 놓는 순간 계산 시작)

    public final ScoreManager scoring = new ScoreManager();
    // 게임이 끝났는가? / 홀드를 사용헀는가?(홀드 여러번 불가) / 놓기 전에 회전을 했는가?(T-spin 전용)
    public boolean gameOver, holdUsed, lastMoveWasRotation;

    // SRS에선 wall-kick(벽에서 회전 가능) 시스템이 있는데 벽에서 회전에 따라 mini T-spin이 결정된다.
    private int lastKickIndex; // 벽에 붙어서 mini T-spin 회전할 때 사용 (맞는 인덱스여야 mini로 인정)
    private long lockElapsed; // 블록이 바닥(쁠록)에 얼마나 닿았는지. (일정 시간 지나면 강제 쌓기)
    private int lockResets; // 락 딜레이 초기화 횟수 (특정 횟수 벗어나면 초기화 안 되고 강제 쌓기)
    private final List<GameListener> listeners = new ArrayList<>(); // 이벤트 처리지만 안 쓰이는 듯.
    private PieceGenerator pieceGenerator; // 다음 블록 만드는 생성기
    private boolean gravityEnabled = true; // 중력 on / off
    private boolean initialHold; // IHS 를 위해 사용
    private int initialRotation; // IRS 를 위해 사용
    private long spawnDelayElapsed; // 스폰 딜레이 설정 값 (쌓고 다음 블록 생성 시간)
    private boolean spawnDelayed; // 스폰 딜레이 켜져있나?

    // 게임 시작 전, 3초 시간
    private static final int COUNTDOWN_MS = 3000;
    private final int countdownDurationMs;
    private int countdownMs; // 3, 2, 1 카운트 다운

    private int elapsedTimeMs; // 현재 게임 시간
    private final int timeLimitMs; // 제한 시간

    private final int targetLines; // 지울 줄 목표
    private boolean goalReached; // 목표 성공 ?

    /// 다른 생성자와 겹칠 수도 있어서 명시적 생성자 선언
    public Game() { this(null); }

    /// 탑 아웃 런
    public Game(int countdownMs) { this(null, 0, 0, countdownMs); }

    /// 울트라
    public Game(int timeLimitMs, int countdownMs) { this(null, timeLimitMs, 0, countdownMs); }

    /** 목표 줄 수를 가장 빨리 채우는 스프린트용 게임. 시작할 때 3초 카운트다운 */
    public static Game sprint(int targetLines) { return new Game(null, 0, Math.max(1, targetLines), COUNTDOWN_MS); }

    /// 매개변수가 NULL 이면 7-bag 시스템 사용 (튜토리얼에서는 생성 시스템이 달라 null이 아님)
    public Game(PieceGenerator generator) {
        this(generator, 0, 0, 0);
    }

    /// 제한 시간, 목표 줄이 포함된 모드
    private Game(PieceGenerator generator, int timeLimitMs, int targetLines, int countdownMs) {
        pieceGenerator = generator;
        this.timeLimitMs = Math.max(0, timeLimitMs);
        this.targetLines = Math.max(0, targetLines);
        this.countdownDurationMs = Math.max(0, countdownMs);
        restart();
    }

    /** 제한 시간이 있는 모드는 남은 초, 기본 모드는 경과 초를 표시한다. */
    public int displayTimeSeconds() {
        if (targetLines > 0 || (countdownDurationMs > 0 && timeLimitMs == 0)) return elapsedTimeMs / 1000;
        return timeLimitMs > 0 ? (timeLimitMs - elapsedTimeMs + 999) / 1000 : (int) timer;
    }

    /** 목표 줄 수. 0이면 목표가 없는 모드. */
    public int targetLines() { return targetLines; }

    /** 목표를 달성해서 끝난 게임인지. (게임 오버와 구분하기 위함. 이때 gameOver도 true가 됨) */
    public boolean goalReached() { return goalReached; }

    /** 스프린트 경과 시간(ms). 카운트다운이 끝난 뒤부터 셈 */
    public int elapsedTimeMs() { return elapsedTimeMs; }

    /** 시작 카운트다운 중인지. 이 동안은 조작·중력·시간이 모두 멈춤 */
    public boolean isCountingDown() { return countdownMs > 0; }

    /** 화면에 보여줄 카운트다운 숫자(3, 2, 1). 카운트다운이 아니면 0. */
    public int countdownSeconds() { return (countdownMs + 999) / 1000; }

    /** 생성기는 다음 restart()부터 적용된다. null은 기본 7-bag 생성기를 뜻한다. */
    public void setPieceGenerator(PieceGenerator generator) { pieceGenerator = generator; }

    public void addListener(GameListener listener) { if (listener != null) listeners.add(listener); }
    public void removeListener(GameListener listener) { listeners.remove(listener); }

    /// 중력 켜고 끄기
    public void setGravityEnabled(boolean enabled) {
        gravityEnabled = enabled;
        gravityElapsed = 0;
        lockElapsed = 0;
    }

    /// 유지 중인 키를 다음 미노의 IHS/IRS에 사용한다. 회전 방향은 -1, 0, 1
    public void setInitialInputs(boolean hold, int rotationDirection) {
        Settings settings = Settings.get();
        initialHold = settings.ihs() && hold;
        initialRotation = settings.irs() ? Integer.signum(rotationDirection) : 0;
    }

    public boolean isSpawnDelayed() { return spawnDelayed; }

    /** 보드를 한 칸 올리고 쓰레기 줄을 추가한다. 위쪽이 넘치면 게임오버 처리한다. */
    public void addGarbageRow(int holeColumn) {
        if (!board.pushGarbageRow(holeColumn)) setGameOver();
    }

    public float calPPS() {
        pps = dropCount / timer;
        return pps;
    }

    /** 보드와 점수, 블록 대기열을 초기 상태로 되돌린다. */
    public void restart() {
        elapsedTimeMs = 0;
        goalReached = false;
        countdownMs = countdownDurationMs;
        dropCount = 0; startCal = false; timer = 0.0f;
        board.clear(); bag.clear(); queue.clear(); active = null; held = null;
        scoring.reset();
        scoring.level = Settings.get().startLevel(); gameOver = false; holdUsed = false;
        lockElapsed = 0; lockResets = 0; gravityElapsed = 0; spawnDelayElapsed = 0; spawnDelayed = false;
        for (int i = 0; i < PREVIEW_COUNT + 1; i++) queue.addLast(nextPiece());
        for (GameListener listener : List.copyOf(listeners)) listener.onRestart();
        if (countdownMs == 0) spawnNext();
    }

    /// 테트리스의 7-bag 시스템을 위한 함수로, 7개의 미노가 균등하게 나오게 하기 위함이다.
    private Tetromino drawPiece() {
        if (bag.isEmpty()) {
            // 한 묶음에 각 블록을 하나씩 넣고 섞어, 블록 종류를 고르게 공급한다.
            List<Tetromino> pieces = new ArrayList<>(List.of(Tetromino.values()));
            Collections.shuffle(pieces, random);
            bag.addAll(pieces);
        }
        return bag.removeFirst();
    }

    /// pieceGenerator이 null 이라면 Tutorial이 아니기 때문에 7bag 시스템을 사용. 아니라면 T미노만 나오는 Tutorial 시스템
    private Tetromino nextPiece() { return pieceGenerator == null ? drawPiece() : pieceGenerator.next(); }

    /** 화면에 보여줄 다음 블록 목록을 반환한다. */
    public List<Tetromino> preview() { return new ArrayList<>(queue).subList(0, Math.min(PREVIEW_COUNT, queue.size())); }

    /// Next 미노를 생성
    private void spawnNext() {
        // 새 블록은 보드 위쪽 숨김 영역에서 시작한다.
        // Next를 최신화한다. (최근 미노 제거, 마지막미노 생성)
        active = takeNextPiece();
        holdUsed = false;
        gravityElapsed = 0;
        // 홀드로 최종 미노를 먼저 결정한 뒤 한 번만 회전한다.
        if (initialHold) {
            swapHeldPiece();
            holdUsed = true;
        }
        enterPiece();
        for (GameListener listener : List.copyOf(listeners)) listener.onSpawn();
    }

    private Tetromino takeNextPiece() {
        Tetromino piece = queue.removeFirst();
        queue.addLast(nextPiece());
        return piece;
    }

    private void swapHeldPiece() {
        Tetromino current = active;
        if (held == null) {
            active = takeNextPiece();
        } else active = held;

        held = current;
    }

    private void enterPiece() {
        x = 3; y = 0; rotation = 0;
        lastMoveWasRotation = false; lockElapsed = 0; lockResets = 0;
        // IRS가 스폰 충돌을 해소할 수 있으므로 최종 위치에서 게임오버를 판정한다.
        if (initialRotation != 0) rotate(initialRotation);
        if (!board.canPlace(active, x, y, rotation)) setGameOver();
    }

    /** dx/dy만큼 이동한다. 충돌하면 false, 이동하면 true를 반환한다. */
    public boolean move(int dx, int dy) {
        if (gameOver || spawnDelayed || active == null || !board.canPlace(active, x + dx, y + dy, rotation)) return false;
        x += dx; y += dy; lastMoveWasRotation = false;
        for (GameListener listener : List.copyOf(listeners)) listener.onMove(dx, dy);
        afterPlayerMove(); return true;
    }

    /** direction이 양수면 시계 방향, 음수면 반시계 방향으로 SRS 회전을 시도한다. */
    public boolean rotate(int direction) {
        int rotationDirection = direction > 0 ? 1 : -1;
        if (countdownMs > 0) return false;
        if (gameOver || spawnDelayed || active == null || active == Tetromino.O_MINO) {
            notifyRotate(rotationDirection);
            return false;
        }
        int from = rotation, to = (rotation + (direction > 0 ? 1 : 3)) & 3;
        // 회전 후 겹치면 SRS 킥 후보를 순서대로 적용해 옆이나 위로 이동을 시도한다.
        int[][] tests = kickTests(active, from, to);
        for (int i = 0; i < tests.length; i++) {
            int nx = x + tests[i][0], ny = y + tests[i][1];
            if (board.canPlace(active, nx, ny, to)) {
                x = nx; y = ny; rotation = to; lastMoveWasRotation = true; lastKickIndex = i;
                afterPlayerMove();
                notifyRotate(rotationDirection);
                return true;
            }
        }
        notifyRotate(rotationDirection);
        return false;
    }

    private void notifyRotate(int direction) {
        for (GameListener listener : List.copyOf(listeners)) listener.onRotate(direction);
    }


    /// 테트리스의 락 딜레이 시스템을 위한 변수. 락 딜레이는 블록이 바닥에 닿자마자 놓아지는 것이 아니라 약간의 유예시간을 주는 시스템
    private void afterPlayerMove() {
        if (board.canPlace(active, x, y + 1, rotation)) lockElapsed = 0;
        else if (lockResets < MAX_LOCK_RESETS) { lockElapsed = 0; lockResets++; }
    }

    /** 가능한 가장 아래까지 내린 뒤 고정한다. 낙하 거리에 따라 점수를 준다. */
    public void hardDrop() {
        if (gameOver || spawnDelayed || active == null || countdownMs > 0) return;
        int distance = 0;
        while (board.canPlace(active, x, y + 1, rotation)) { y++; distance++; }
        scoring.onHardDrop(distance);
        lockPiece();
    }

    /**
     * 소프트 드롭. 키를 누르고 있는 동안 GamePanel의 반복 입력 대신에도
     * 실제 중력 속도를 기준으로 처리할 수 있도록 한 칸을 즉시 내림
     */
    public void softDrop() {
        if (gameOver) return;
        if (move(0, 1)) scoring.onSoftDrop(1);
    }

    /** 현재 블록을 Hold 칸과 바꾸며, 블록 하나당 한 번만 허용한다. */
    public void hold() {
        if (gameOver || holdUsed || spawnDelayed || active == null) return;
        if (held == null) gravityElapsed = 0;
        swapHeldPiece();
        holdUsed = true;
        enterPiece();
    }

    /** 타이머가 전달한 경과 시간만큼 중력 낙하와 락 지연을 진행한다. */
    public void tick(int elapsedMs) {
        if (gameOver) return;
        if (countdownMs > 0) {   // 스프린트 시작 카운트다운: 끝날 때까지 시간과 중력이 멈춘다.
            countdownMs = Math.max(0, countdownMs - elapsedMs);
            if (countdownMs == 0) spawnNext();
            return;
        }
        if (targetLines > 0 || (countdownDurationMs > 0 && timeLimitMs == 0)) {
            elapsedTimeMs += Math.max(0, elapsedMs);
        }
        if (timeLimitMs > 0) {
            elapsedTimeMs += Math.min(Math.max(0, elapsedMs), timeLimitMs - elapsedTimeMs);
            if (elapsedTimeMs >= timeLimitMs) {
                setGameOver();
                return;
            }
        }
        elapsedMs = Math.min(100, elapsedMs);
        for (GameListener listener : List.copyOf(listeners)) listener.onTick(elapsedMs);

        if (spawnDelayed) {
            spawnDelayElapsed += elapsedMs;
            if (spawnDelayElapsed >= Settings.get().spawnDelayMs()) {
                spawnDelayed = false;
                spawnDelayElapsed = 0;
                spawnNextAfterLock();
            }
            return;
        }

        if (startCal) {
            timer += elapsedMs / 1000.0f;
        }
        // 중력을 끈 게임(CPU 봇)도 스폰 딜레이와 PPS 계산용 시간은 위에서 흘러가야 한다.
        applyGravity(elapsedMs);
    }

    private void applyGravity(int elapsedMs) {
        if (!gravityEnabled) return;
        Settings settings = Settings.get();
        double gravityScale = settings.difficulty().gravityScale;
        int gravity = gravityMs(scoring.level, gravityScale);
        // SDF는 Down 키를 누르고 있는 동안 중력 간격을 줄여 빠르게 낙하시킴
        // GamePanel의 반복 입력과 중복으로 과도하게 빨라지지 않도록 별도 누적값으로 처리
        if (softDropHeld) gravity = softDropGravityMs(gravity, settings.sdf());
        gravityElapsed += elapsedMs;
        while (gravityElapsed >= gravity) {
            gravityElapsed -= gravity;
            if (!board.canPlace(active, x, y + 1, rotation)) break;
            y++; lastMoveWasRotation = false;
        }
        if (!board.canPlace(active, x, y + 1, rotation)) {
            lockElapsed += elapsedMs;
            if (lockElapsed >= lockDelayMs(scoring.level, gravityScale)) lockPiece();
        } else lockElapsed = 0;
    }

    /** 레벨과 난이도에 따른 일반 낙하 간격(ms). */
    private static int gravityMs(int level, double gravityScale) {
        int base = 800 - (level - 1) * 60;
        return Math.max(40, (int) Math.round(base * gravityScale));
    }

    /** 소프트 드롭 중에는 일반 낙하 간격을 SDF로 줄인다. */
    private static int softDropGravityMs(int gravityMs, int sdf) {
        return Math.max(16, gravityMs / Math.max(1, sdf));
    }

    /** 레벨과 난이도에 따른 블록 고정 지연(ms). */
    private static int lockDelayMs(int level, double gravityScale) {
        int base = (int) Math.round(500 * gravityScale);
        int levelReduction = Math.max(0, level - 1) * 10;
        return Math.max(100, base - levelReduction);
    }

    private int gravityElapsed;
    private boolean softDropHeld;

    public void setSoftDropHeld(boolean held) {
        if (softDropHeld != held) gravityElapsed = 0;
        softDropHeld = held;
    }

    private void lockPiece() {
        // 마지막 조작이 회전이고 T 블록의 세 모서리가 막힌 경우 T-spin 점수를 적용한다.
        boolean spin = active == Tetromino.T_MINO && lastMoveWasRotation && isTSpin();
        boolean mini = spin && isMiniTSpin();
        Tetromino lockedType = active;
        boolean entirelyInHiddenRows = true;
        for (int[] cell : active.cells(rotation)) {
            if (y + cell[1] >= Board.HIDDEN_ROWS) {
                entirelyInHiddenRows = false;
                break;
            }
        }

        board.lock(active, x, y, rotation);
        int cleared = board.clearLines();
        if (cleared > 0)
            for (GameListener listener : List.copyOf(listeners)) listener.onLinesCleared(cleared);
        // 줄 삭제를 먼저 알린 뒤 onLock을 알린다. (대전 모드에서 이번 블록이 줄을 지웠는지 알 수 있도록)
        for (GameListener listener : List.copyOf(listeners)) listener.onLock(lockedType);
        if (entirelyInHiddenRows) { setGameOver(); return; }
        startCal = true; // pps 계산 시작
        dropCount++; // 드랍 수 + 1
        ScoreManager.Spin spinType = !spin ? ScoreManager.Spin.NONE
                : (mini ? ScoreManager.Spin.MINI : ScoreManager.Spin.FULL);
        boolean allClear = cleared > 0 && board.isEmpty();
        boolean b2b = scoring.backToBack; // 백투백은 이번 블록 전의 값이 필요해서 onLock 전에 저장 (onLock이 값을 바꿈)
        scoring.onLock(cleared, spinType, allClear);

        finishPieceLock(cleared, spinType, b2b, allClear);
    }

    private void finishPieceLock(int cleared, ScoreManager.Spin spinType, boolean b2b, boolean allClear) {
        // 대전 모드: 상대에게 보낼 공격 줄 수를 계산해서 알린다.
        // 콤보는 onLock 후의 값 = 화면에 보이는 "N Combo"와 같은 숫자
        int attackLines = calculateAttackLines(cleared, spinType, b2b, allClear, scoring.combo);
        if (attackLines > 0)
            for (GameListener listener : List.copyOf(listeners)) listener.onAttackSent(attackLines);

        if (targetLines > 0 && scoring.lines >= targetLines) { setGoalReached(); return; }
        int delay = Settings.get().spawnDelayMs();
        if(delay > 0) {
            active = null;
            spawnDelayed = true;
            spawnDelayElapsed = 0;
        } else {
            spawnNextAfterLock();
        }
    }

    /// 대전 모드 공격 줄 수를 계산한다. (테트리스, T-스핀, 콤보, 퍼펙트 클리어 보너스 반영)
    private int calculateAttackLines(int cleared, ScoreManager.Spin spin,
                                     boolean b2b, boolean allClear, int combo)
    {
        int lines = spin != ScoreManager.Spin.NONE ?
                calculateSpinAttack(cleared, b2b)
                : calculateNormalAttack(cleared, b2b);

        if (allClear) lines += 10;

        // 콤보 보너스는 2 Combo부터. (줄을 못 지우면 combo가 -1이 되므로 보너스 없음)
        if (combo >= 2) {
            if (combo <= 3) lines += 1;
            else if (combo <= 5) lines += 2;
            else if (combo <= 8) lines += 3;
            else lines += 4;
        }
        return lines;
    }

    private int calculateSpinAttack(int cleared, boolean b2b) {
        int lines = 0;
        if (cleared == 1) lines = 2;
        else if (cleared == 2) lines = 4;
        else if (cleared >= 3) lines = 6;

        if (b2b && cleared > 0) lines += 1;

        return lines;
    }

    private int calculateNormalAttack(int cleared, boolean b2b) {

        int lines = 0;
        if (cleared == 2) lines = 1;
        else if (cleared == 3) lines = 2;
        else if (cleared == 4) {
            lines = 4;
            if (b2b) lines += 1;
        }
        return lines;
    }

    private void spawnNextAfterLock() {
        for (GameListener listener : List.copyOf(listeners)) listener.onBeforeSpawn();
        if (gameOver) return;
        spawnNext();
    }

    /** 목표 줄 수를 채워 끝낸다. 게임 오버와 달리 onGameOver 대신 onGoalReached가 호출된다. */
    private void setGoalReached() {
        if (gameOver) return;
        goalReached = true;
        gameOver = true;
        for (GameListener listener : List.copyOf(listeners)) listener.onGoalReached();
    }

    private void setGameOver() {
        if (gameOver) return;
        gameOver = true;
        for (GameListener listener : List.copyOf(listeners)) listener.onGameOver();
    }

    private boolean isTSpin() {
        int px = x + 1, py = y + 1, corners = 0;
        for (int[] d : new int[][]{{-1,-1},{1,-1},{-1,1},{1,1}})
            if (isCornerOccupied(px + d[0], py + d[1])) corners++;
        return corners >= 3;
    }
    private boolean isCornerOccupied(int cx, int cy) {
        return cx < 0 || cx >= Board.WIDTH || cy < Board.MIN_ROW || cy >= Board.HEIGHT
                || board.occupied(cx, cy);
    }
    private boolean isMiniTSpin() {
        if (lastKickIndex == 4) return false;
        int px = x + 1, py = y + 1, front = 0;
        int[][] corners = switch (rotation) {
            case 0 -> new int[][]{{-1,-1},{1,-1}};
            case 1 -> new int[][]{{1,-1},{1,1}};
            case 2 -> new int[][]{{-1,1},{1,1}};
            default -> new int[][]{{-1,-1},{-1,1}};
        };
        for (int[] d : corners) if (isCornerOccupied(px + d[0], py + d[1])) front++;
        return front < 2;
    }


    // 미노가 벽에 딱 붙어서 회전을 할 때, 기존에는 회전이 안 되지만 회전을 위한 함수
    private static int[][] kickTests(Tetromino type, int from, int to) {
        // 킥 표의 y 좌표는 화면 좌표계(아래쪽이 양수)에 맞춰 저장되어 있다.
        if (type == Tetromino.I_MINO) return switch (from + "-" + to) {
            case "0-1" -> kicks(0,0, -2,0, 1,0, -2,1, 1,-2);
            case "1-0" -> kicks(0,0, 2,0, -1,0, 2,-1, -1,2);
            case "1-2" -> kicks(0,0, -1,0, 2,0, -1,2, 2,-1);
            case "2-1" -> kicks(0,0, 1,0, -2,0, 1,-2, -2,1);
            case "2-3" -> kicks(0,0, 2,0, -1,0, 2,-1, -1,2);
            case "3-2" -> kicks(0,0, -2,0, 1,0, -2,1, 1,-2);
            case "3-0" -> kicks(0,0, 1,0, -2,0, 1,-2, -2,1);
            default -> kicks(0,0, -1,0, 2,0, -1,2, 2,-1);
        };
        return switch (from + "-" + to) {
            case "0-1" -> kicks(0,0, -1,0, -1,-1, 0,2, -1,2);
            case "1-0" -> kicks(0,0, 1,0, 1,1, 0,-2, 1,-2);
            case "1-2" -> kicks(0,0, 1,0, 1,1, 0,-2, 1,-2);
            case "2-1" -> kicks(0,0, -1,0, -1,-1, 0,2, -1,2);
            case "2-3" -> kicks(0,0, 1,0, 1,-1, 0,2, 1,2);
            case "3-2" -> kicks(0,0, -1,0, -1,1, 0,-2, -1,-2);
            case "3-0" -> kicks(0,0, -1,0, -1,1, 0,-2, -1,-2);
            default -> kicks(0,0, 1,0, 1,-1, 0,2, 1,2);
        };
    }

    // 실제로 벽에서 회전을 위한 부분
    private static int[][] kicks(int... values) {
        int[][] result = new int[values.length / 2][2];
        for (int i = 0; i < result.length; i++) { result[i][0] = values[i * 2]; result[i][1] = values[i * 2 + 1]; }
        return result;
    }
}

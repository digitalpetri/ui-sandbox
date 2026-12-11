# Shared by the session and the commands. Sourced, never run.
#
# A script that sources this must not make its own variables readonly: bash refuses a
# function's `local` when a readonly variable of the same name exists.

# The caller's settings, with the contract's defaults. An empty value counts as unset: that is
# what a compose file passes for a variable it has no value for.
: "${SCREEN_WIDTH:=1920}" "${SCREEN_HEIGHT:=1080}" "${SCREEN_DEPTH:=24}"
: "${VIDEO_FPS:=15}" "${VIDEO_MAX_SECONDS:=900}"
: "${DESKTOP_VNC:=off}" "${DESKTOP_CONTROL:=off}"

# What the session and the commands know about running things. It lives in the runtime
# directory, which the session empties when it starts, so nothing here survives a restart.
readonly state_dir="${XDG_RUNTIME_DIR:?}/desktop"
readonly video_state="$state_dir/video"
readonly apps_state="$state_dir/apps"

# The out directory, where logs and video go: /sandbox/out, where a caller mounts a
# directory, unless the caller names another in DESKTOP_OUT_DIR. A caller that mounts a
# directory at the path it has on the host, and names it here, is given paths that mean the
# same on both sides.
readonly out_dir="${DESKTOP_OUT_DIR:-/sandbox/out}"

# The container's output, reachable from any process. A `docker exec` has a stdout of its own;
# the one `docker logs` shows belongs to the container's first process.
readonly container_output=/proc/1/fd/1

# What a setting may be. The session refuses a bad value when the container starts; a command
# checks again, because `docker exec --env` can give it a value of its own.
#
# - A display's sides: an X server holds a size in 16 bits and wraps a larger one without a
#   word, so the limit is set well inside that, at 8K.
# - The frame rate: above 60 the capture can't keep up, and what it writes is not a video.
readonly -A setting_ranges=(
  [SCREEN_WIDTH]="16 7680"
  [SCREEN_HEIGHT]="16 4320"
  [VIDEO_FPS]="1 60"
  [VIDEO_MAX_SECONDS]="1 86400"
)

# The control server's port.
readonly control_port=7900

# Succeeds when the control server is asked for and has the token it needs: visible ASCII
# with no space. Without one it is not started, because whoever reaches it can type anything
# into the session.
control_wanted() {
  [[ $DESKTOP_CONTROL == on && ${DESKTOP_CONTROL_TOKEN:-} =~ ^[!-~]+$ ]]
}

# Succeeds when something listens on a port of the container's own. The shell opens the
# connection itself.
listening() {
  timeout 2 bash -c "exec 3<> /dev/tcp/127.0.0.1/$1" 2> /dev/null
}

# Ends a command the way the contract asks: a message on stderr and a non-zero status.
fail() {
  echo "${0##*/}: $*" >&2
  exit 1
}

# Prints a command's description, which is the comment at the top of its file, when it is
# asked for help.
help_if_asked() {
  [[ ${1:-} == --help || ${1:-} == -h ]] || return 0

  sed -n -e '2,${ /^#/!q; s/^# \{0,1\}//p; }' "$0"
  exit 0
}

# Says what is wrong with a setting. Fails, with nothing said, when the setting is fine.
setting_problem() {
  local variable="$1"
  local value="${!variable}"
  local low high

  if [[ $variable == SCREEN_DEPTH ]]; then
    case "$value" in
      8 | 15 | 16 | 24) return 1 ;;
    esac

    echo "SCREEN_DEPTH must be 8, 15, 16 or 24, the depths a video can be made from, not '$value'"
    return 0
  fi

  read -r low high <<< "${setting_ranges[$variable]}"

  if [[ $value =~ ^[1-9][0-9]{0,8}$ ]] && ((value >= low && value <= high)); then
    return 1
  fi

  echo "$variable must be a whole number from $low to $high, not '$value'"
}

# Ends a command if one of its settings is not usable.
require_setting() {
  local problem

  if problem="$(setting_problem "$1")"; then
    fail "$problem"
  fi
}

# Prints the one line of JSON a command answers with. The arguments are jq's: values, then
# the object built from them. Never coloured, even when `docker exec -t` gives it a terminal.
print_json() {
  jq --null-input --compact-output --monochrome-output "$@"
}

# Makes a directory under the out directory, and ends a command if it can't write there.
# Writing one line finds a directory that is full as well as one that is closed, and either
# would otherwise show only as a file that stays empty.
require_writable() {
  local probe="$1/.writable.$$"
  local writable=true

  { mkdir -p "$1" && echo > "$probe"; } 2> /dev/null || writable=false

  # A full directory lets the file be made and then refuses the line. Either way it goes.
  rm -f "$probe" 2> /dev/null || true

  [[ $writable == true ]] || fail "can't write to $1: is $out_dir full, or not writable by $(id -un)?"
}

# A name becomes a file name and a log prefix, so it may hold nothing that means something to
# a path or a shell.
require_name() {
  [[ $1 =~ ^[A-Za-z0-9][A-Za-z0-9._-]{0,63}$ ]] \
    || fail "'$1' is not a usable name: letters, digits, '.', '_' and '-', starting with a letter or digit"
}

# Copies stdin to stdout as it arrives, with a name in front of every line.
prefix_lines() {
  local name="$1"

  # The name goes into a sed replacement, where these three characters mean something.
  name="${name//\\/\\\\}"
  name="${name//&/\\&}"
  name="${name//|/\\|}"

  sed --unbuffered -e "s|^|[$name] |"
}

# Copies stdin to the container's output, with a name in front of every line. If the output
# can't be opened the lines are dropped: whatever is writing them must not block or break.
to_container_output() {
  if [[ -w $container_output ]]; then
    prefix_lines "$1" >> "$container_output"
  else
    cat > /dev/null
  fi
}

# Prints the display's width, height and depth. Fails when the display doesn't answer within
# two seconds: a display server that is stopped, not gone, would keep the question waiting
# for ever, and each health check would leave its processes behind.
display_geometry() {
  timeout 2 xdpyinfo 2> /dev/null | awk '
    /^ +dimensions:/ { split($2, size, "x") }
    /^ +depth of root window:/ { depth = $5 }
    END {
      if (!depth) exit 1
      print size[1], size[2], depth
    }'
}

# Waits while a command keeps succeeding. Fails if it still does after the given number of
# seconds.
wait_while() {
  # EPOCHREALTIME is seconds with six decimals, so without its point it is microseconds.
  local deadline=$((${EPOCHREALTIME/[.,]/} + $1 * 1000000))
  shift

  while "$@"; do
    ((${EPOCHREALTIME/[.,]/} < deadline)) || return 1
    sleep 0.1
  done
}

# Succeeds while a process, or with a negative number a process group, exists.
exists() {
  kill -0 -- "$1" 2> /dev/null
}

# Succeeds while a file is not there, or is empty.
missing() {
  [[ ! -s $1 ]]
}

# Waits until a process or a process group is gone. Fails if it is still there after the
# given number of seconds.
wait_until_gone() {
  wait_while "$2" exists "$1"
}

# What tells a process from every other, now or later: its pid and the moment it started.
# A pid alone may be another process's by the time it is looked at. Fails if there is no
# such process.
process_identity() {
  local stat

  stat="$(cat "/proc/$1/stat" 2> /dev/null)" || return 1

  # After the process's name, which may hold spaces and brackets, the fields are counted
  # from the third. The start time is the 22nd.
  # shellcheck disable=SC2086
  set -- "$1" ${stat##*) }

  echo "$1 ${21}"
}

# Succeeds while the process with the given identity is still there.
same_process() {
  [[ $(process_identity "${1%% *}") == "$1" ]]
}

# A video's state is a directory: the file it writes, who runs it, ffmpeg's log, and when it
# ended. There are two. `current` is the video that video-stop names. `starting` is one
# that video-start has begun and not yet seen capture: until then it changes nothing about
# what video-stop names, so a start that fails loses no one a finished video.
#
# Everything here runs under the video lock: one video-start or video-stop at a time.

# Succeeds while the video in a state directory is still being captured.
video_running() {
  local runner

  runner="$(cat "$1/runner" 2> /dev/null)" || return 1

  [[ -n $runner ]] && same_process "$runner"
}

# Succeeds once ffmpeg has begun to capture: it describes its output when it has opened both
# the display and the file.
video_began() {
  grep --quiet 'Output #0' "$1/log" 2> /dev/null
}

# Prints the moment capture began, in milliseconds on the container's clock. ffmpeg stamps
# each frame with that clock and reports the first stamp, in seconds, when it describes the
# display.
video_started_millis() {
  local started

  started="$(sed -n '/Duration: N\/A, start: /{s/.*start: \([0-9]*\)\.\([0-9]\{3\}\).*/\1\2/p;q}' "$1/log" 2> /dev/null)"

  [[ -n $started ]] && echo "$started"
}

# Ends, at once, whatever runs the video in a state directory.
kill_video() {
  local runner

  runner="$(cat "$1/runner" 2> /dev/null)" || return 0

  if [[ -n $runner ]] && same_process "$runner"; then
    # The runner leads a process group that holds ffmpeg too.
    kill -KILL -- "-${runner%% *}" 2> /dev/null || true
    wait_while 5 same_process "$runner" || true
  fi
}

# Settles what a video-start that was cut short left behind. If its ffmpeg had begun to
# capture, that video becomes the current one: it is running, or it ran, and video-stop will
# name it. If not, the start had not happened yet, and what it started is ended.
adopt_video() {
  local starting="$video_state/starting"

  [[ -d $starting ]] || return 0

  # A runner writes down who it is within milliseconds of starting. If video-start was
  # killed in between, the runner gets a second to do it, so that it can be found and
  # ended. If video-start was killed before it began one, none comes.
  wait_while 1 missing "$starting/runner" || true

  if video_began "$starting"; then
    rm -rf "$video_state/current"
    mv "$starting" "$video_state/current"
  else
    kill_video "$starting"
    rm -rf "$starting"
  fi
}

# Stops the current video, if it is still running, and waits, for at most the given number
# of seconds, for ffmpeg to finish the file. Fails when no video was running.
finish_video() {
  local patience="$1"
  local current="$video_state/current"
  local runner

  adopt_video

  video_running "$current" || return 1

  runner="$(< "$current/runner")"

  # The runner passes the request on to ffmpeg, which writes what it holds and exits. The
  # file is written in fragments, so it plays even if ffmpeg has to be killed; only the last
  # moments are lost.
  kill -TERM "${runner%% *}" 2> /dev/null || true

  if ! wait_while "$patience" same_process "$runner"; then
    kill_video "$current"

    echo "killed, after $patience s without an answer: $(cat "$current/file" 2> /dev/null)" \
      | to_container_output video
  fi
}

# An application is the command app-start ran and every process that command left in its
# process group. The command leads the group, so its pid is the group's id too. A launcher
# that starts the real application and exits is still a running application.

# Prints the pid of an application's command, whether or not it is still running. Fails when
# no application by that name was started.
app_pid() {
  local state="$apps_state/$1"

  [[ -s $state/pid ]] || return 1

  cat "$state/pid"
}

# Succeeds while the command with the given pid, or a process left in its group, exists.
app_alive() {
  # The command is asked for as well as the group: it exists a moment before its group does.
  exists "$1" || exists "-$1"
}

# Sends a signal to an application by its pid: to its group, or to the command alone if it
# has not made its group yet.
signal_app() {
  kill "-$1" -- "-$2" 2> /dev/null || kill "-$1" "$2" 2> /dev/null || true
}

# Succeeds while an application that app-start began is still running.
app_running() {
  local pid

  pid="$(app_pid "$1")" || return 1

  # The exit status is written once, when the last process is gone. After that the pid means
  # nothing: another process may hold it.
  [[ ! -s $apps_state/$1/exit-code ]] && app_alive "$pid"
}

# Prints the exit status of an application that has ended: that of the command app-start ran.
# Fails if there is none to print.
app_exit_code() {
  local state="$apps_state/$1"
  local runner

  runner="$(cat "$state/runner" 2> /dev/null)" || runner=""

  # The application's parent, app-run, writes the status down a moment after the application
  # is gone. If app-run is gone too, nobody will, and there is nothing to wait for.
  for _ in {1..50}; do
    [[ ! -s $state/exit-code ]] || break

    if [[ -z $runner ]] || ! exists "$runner"; then
      break
    fi

    sleep 0.1
  done

  [[ -s $state/exit-code ]] || return 1

  cat "$state/exit-code"
}

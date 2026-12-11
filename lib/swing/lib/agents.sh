# What the Swing driver commands in /opt/ui-sandbox/swing/ share when they speak to the Swing
# agents in the container. Sourced, never run, by a command that has sourced common.sh.
#
# The base has no agent and no JVM. A JVM that is started with the agent, and shows a
# window, takes the first port of the agent's range that is free at that moment, so a port
# says nothing of who has it: an agent is asked, and it says which JVM it is in.

# The ports an agent may have taken: one port, or a range, and the agent's own default when
# nothing is said. With 0 the system chose each agent's port, and only the agent's own line
# says which.
agent_ports="${SWING_AGENT_PORT:-7800-7815}"

# The revision of MCP the agent speaks, and the only one.
agent_revision=2026-07-28

# How long an agent that is only asked who it is may take to answer, in seconds.
agent_discover_seconds=5

# Usage: agent_post <port> <seconds> <method> [<tool> [<its arguments, as JSON>]]
# Sends one request to whatever listens on a port, in the revision of MCP the agent speaks,
# and prints the answer, whatever its status: an agent says why it refuses a request in the
# answer's body. Fails when the arguments are not a JSON object, or when nothing answers
# within the seconds given, which a caller sets by the time the tool itself may take.
#
# A tool given without its arguments has them on standard input. They may then be longer
# than a word of a command line, which Linux holds to 128 KiB.
#
# jq writes the request, so a name or an argument is data wherever it lands. The token
# reaches curl in a file of headers, and the arguments reach jq and the request curl on their
# standard input: none is an argument, where every process in the container could read it.
agent_post() {
  local port="$1" seconds="$2" method="$3" tool="${4:-}"
  local arguments="" request

  if (($# >= 5)); then
    arguments="$5"
  elif [[ -n $tool ]]; then
    arguments="$(cat)"
  fi

  [[ -n $arguments ]] || arguments='{}'

  local headers=(
    "Authorization: Bearer $SWING_AGENT_TOKEN"
    "Content-Type: application/json"
    "MCP-Protocol-Version: $agent_revision"
    "Mcp-Method: $method"
  )

  if [[ -n $tool ]]; then
    # A name goes into a header, which ends at the end of a line.
    [[ $tool =~ ^[!-~]+$ ]] || return 1

    headers+=("Mcp-Name: $tool")
  fi

  # The variables in the filter are jq's own.
  # shellcheck disable=SC2016
  request="$(
    jq --compact-output --slurp \
      --arg revision "$agent_revision" \
      --arg method "$method" \
      --arg tool "$tool" '
        if length != 1 then error("the arguments are not one value") end

        | .[0] as $arguments

        | {
          "io.modelcontextprotocol/protocolVersion": $revision,
          "io.modelcontextprotocol/clientCapabilities": {}
        } as $meta

        | if ($arguments | type) != "object" then error("the arguments are not an object") end

        | {
            jsonrpc: "2.0",
            id: 1,
            $method,
            params: (if $tool == "" then {} else {name: $tool, $arguments} end + {_meta: $meta})
          }' <<< "$arguments"
  )" || return 1

  curl --silent --connect-timeout 1 --max-time "$seconds" \
    --header @<(printf '%s\n' "${headers[@]}") \
    --data-binary @- \
    "http://127.0.0.1:$port/mcp" <<< "$request"
}

# Usage: agent_asked <port> <seconds> <tool> <its arguments, as JSON>
# Asks the agent on a port, and prints what the tool returned. Prints nothing, and fails,
# when the agent does not answer or the tool fails.
agent_asked() {
  agent_post "$1" "$2" tools/call "$3" "$4" \
    | jq --exit-status --compact-output \
      'select(.result.isError != true) | .result.content[] | select(.type == "text") | .text | fromjson'
}

# Prints every agent on a port of the range, a line of JSON each, in the order of the
# ports: the port, and what the agent says of the JVM it is in.
#
#   {"port": 7801, "pid": 4973, "main": "com.example.Main", "executable": "/opt/java/25/bin/java", "startedAtEpochMs": 1794462156920}
#
# A port that nothing holds, or that something else holds, gives no line.
agents() {
  local first="${agent_ports%-*}" last="${agent_ports#*-}" port

  for ((port = first; port <= last; port++)); do
    # Nothing listens on most ports of a range. A connection to the container's own
    # loopback is refused at once, so the shell tries each itself, and only a port that
    # something holds costs a request.
    (exec 3<> "/dev/tcp/127.0.0.1/$port") 2> /dev/null || continue

    # The variable in the filter is jq's own.
    # shellcheck disable=SC2016
    agent_post "$port" "$agent_discover_seconds" server/discover 2> /dev/null \
      | jq --compact-output --argjson port "$port" \
        '.result._meta["com.digitalpetri.swingagent/jvm"] | objects | {$port} + .' 2> /dev/null \
      || true
  done
}

import { existsSync, readdirSync } from 'node:fs';
import path from 'node:path';

const AGENT_JAR_PATTERN = /^loontail-minecraft-network-agent-.*\.jar$/;

/** Newest agent jar under `<agentDir>/build/libs`, or throw with a build hint. */
export const findAgentJar = (agentDir: string): string => {
  const libsDir = path.join(agentDir, 'build', 'libs');
  if (!existsSync(libsDir)) {
    throw new Error(`Agent jar not found in ${libsDir}. Build it first: npm run build:agent`);
  }
  const jar = readdirSync(libsDir)
    .filter((file) => AGENT_JAR_PATTERN.test(file))
    .sort()
    .pop();
  if (!jar) {
    throw new Error(`No agent jar in ${libsDir}. Build it first: npm run build:agent`);
  }
  return path.join(libsDir, jar);
};

export type AgentJvmArgsOptions = {
  readonly jar: string;
  readonly serviceUrl: string;
  readonly devMode: boolean;
  readonly debug: boolean;
  readonly lang?: string;
};

/** The `-javaagent`/`-D…` flags that attach and configure the network agent. */
export const agentJvmArgs = (options: AgentJvmArgsOptions): string[] => {
  const args = [`-javaagent:${options.jar}`, `-Dloontail.network.serviceUrl=${options.serviceUrl}`];
  if (options.devMode) args.push('-Dloontail.network.devMode=true');
  if (options.debug) args.push('-Dloontail.network.debug=true');
  if (options.lang) args.push(`-Dloontail.network.lang=${options.lang}`);
  return args;
};
